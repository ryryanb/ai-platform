package com.bondocsystems.chat.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import com.bondocsystems.chat.exception.ResourceNotFoundException;
import com.bondocsystems.chat.model.Conversation;
import com.bondocsystems.chat.model.Message;
import com.bondocsystems.chat.model.MessageRole;
import com.bondocsystems.chat.repository.ConversationRepository;
import com.bondocsystems.chat.repository.MessageRepository;

import jakarta.transaction.Transactional;
import reactor.core.publisher.Flux;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final int CONVERSATION_TITLE_MAX_LENGTH = 60;

    private final ChatClient chatClient;
    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final PromptEngineeringService promptEngineeringService;
    private final FinancialContextClient financialContextClient;

    /**
     * Switches optional AI-007 response-level checks. Never disables customer
     * authorization or authenticated financial context retrieval.
     */
    @Value("${fintech.ai.strict-grounding-enabled:true}")
    private boolean strictGroundingEnabled = true;

    public ChatService(
            ChatClient chatClient,
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            PromptEngineeringService promptEngineeringService,
            FinancialContextClient financialContextClient) {
        this.chatClient = chatClient;
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.promptEngineeringService = promptEngineeringService;
        this.financialContextClient = financialContextClient;
    }

    public String chat(String message) {
        String refusal = FinancialWriteIntentGuard.refusalIfWriteRequest(message);
        if (refusal != null) return refusal;
        long start = System.nanoTime();
        String response = chatClient.prompt(promptEngineeringService.buildPrompt(message)).call().content();
        log.info("LLM response time: {} ms", (System.nanoTime() - start) / 1_000_000);
        return response;
    }

    public Flux<String> stream(String prompt) {
        String refusal = FinancialWriteIntentGuard.refusalIfWriteRequest(prompt);
        if (refusal != null) return Flux.just(refusal);
        return chatClient.prompt(promptEngineeringService.buildPrompt(prompt)).stream().content();
    }

    @Transactional
    public Message sendMessage(UUID conversationId, String message, String customerId, String bearerToken) {
        Conversation conversation = getOwnedConversation(conversationId, customerId);
        Message userMessage = createMessage(conversation, MessageRole.USER, message);
        messageRepository.save(userMessage);

        if (conversation.getTitle() == null) {
            conversation.setTitle(generateConversationTitle(message));
            conversation.setUpdatedAt(Instant.now());
            conversationRepository.save(conversation);
        }

        // AI-009: refuse financial mutation instructions before context retrieval or
        // inference, regardless of AI-007 strictness or the AI-010 privacy switch.
        String financialWriteRefusal = FinancialWriteIntentGuard.refusalIfWriteRequest(message);
        if (financialWriteRefusal != null) {
            return messageRepository.save(createMessage(conversation, MessageRole.ASSISTANT, financialWriteRefusal));
        }
        List<Message> history = messageRepository.findByConversationIdOrderByCreatedAt(conversationId);
        String financialContext = financialContextClient.getContext(bearerToken);
        // Merchant rankings are computed locally from authorized transaction data:
        // AI-010 may remove merchant names from the LLM context, so do not
        // depend on optional AI-007 response strictness for this operation.
        String merchantRanking = MerchantSpendingAnswerService.answer(message, financialContext);
        String deterministic = merchantRanking != null ? merchantRanking
                : strictGroundingEnabled ? FinancialQuestionAnswerService.answer(message, financialContext) : null;
        String missingData = strictGroundingEnabled && deterministic == null
                ? FinancialEvidenceService.missingDataAnswer(message, financialContext) : null;
        String aiResponse;
        if (deterministic != null) {
            aiResponse = deterministic;
        } else if (missingData != null) {
            aiResponse = missingData;
        } else {
            Prompt prompt = promptEngineeringService.buildConversationPrompt(history, financialContext);
            aiResponse = chatClient.prompt(prompt).call().content();
            if (strictGroundingEnabled && FinancialEvidenceService.isFinancialQuestion(message)) {
                aiResponse = FinancialEvidenceService.verifiedAnswer(aiResponse, financialContext);
            }
        }

        Message assistantMessage = createMessage(conversation, MessageRole.ASSISTANT, aiResponse);
        return messageRepository.save(assistantMessage);
    }

    @Transactional
    public Conversation createConversation(String customerId) {
        if (customerId == null || customerId.isBlank()) {
            throw new AccessDeniedException("A customer identity is required");
        }
        Instant now = Instant.now();
        Conversation conversation = new Conversation();
        conversation.setCustomerId(customerId);
        conversation.setCreatedAt(now);
        conversation.setUpdatedAt(now);
        return conversationRepository.save(conversation);
    }

    @Transactional
    public List<Message> getConversationHistory(UUID conversationId, String customerId) {
        getOwnedConversation(conversationId, customerId);
        return messageRepository.findByConversationIdOrderByCreatedAt(conversationId);
    }

    @Transactional
    public List<Conversation> getConversations(String customerId) {
        if (customerId == null || customerId.isBlank()) {
            throw new AccessDeniedException("A customer identity is required");
        }
        return conversationRepository.findAllByCustomerIdOrderByUpdatedAtDesc(customerId);
    }

    public Flux<String> streamMessage(UUID conversationId, String message, String customerId, String bearerToken) {
        Conversation conversation = getOwnedConversation(conversationId, customerId);
        messageRepository.save(createMessage(conversation, MessageRole.USER, message));

        if (conversation.getTitle() == null) {
            conversation.setTitle(generateConversationTitle(message));
            conversation.setUpdatedAt(Instant.now());
            conversationRepository.save(conversation);
        }

        String financialWriteRefusal = FinancialWriteIntentGuard.refusalIfWriteRequest(message);
        if (financialWriteRefusal != null) {
            return Flux.defer(() -> {
                saveAssistantMessage(conversation, financialWriteRefusal);
                return Flux.just(financialWriteRefusal);
            });
        }
        List<Message> history = messageRepository.findByConversationIdOrderByCreatedAt(conversationId);
        String financialContext = financialContextClient.getContext(bearerToken);
        // Merchant rankings are computed locally from authorized transaction data:
        // AI-010 may remove merchant names from the LLM context, so do not
        // depend on optional AI-007 response strictness for this operation.
        String merchantRanking = MerchantSpendingAnswerService.answer(message, financialContext);
        String deterministic = merchantRanking != null ? merchantRanking
                : strictGroundingEnabled ? FinancialQuestionAnswerService.answer(message, financialContext) : null;
        String missingData = strictGroundingEnabled && deterministic == null
                ? FinancialEvidenceService.missingDataAnswer(message, financialContext) : null;
        String immediateAnswer = deterministic != null ? deterministic : missingData;
        if (immediateAnswer != null) {
            return Flux.defer(() -> {
                saveAssistantMessage(conversation, immediateAnswer);
                return Flux.just(immediateAnswer);
            });
        }
        Prompt prompt = promptEngineeringService.buildConversationPrompt(history, financialContext);

        // Financial responses are validated before release: streaming unvalidated
        // tokens would leak an unsupported amount before it could be checked.
        if (strictGroundingEnabled && FinancialEvidenceService.isFinancialQuestion(message)) {
            return chatClient.prompt(prompt).stream().content()
                    .collectList()
                    .flatMapMany(chunks -> {
                        String raw = String.join("", chunks);
                        String verified = FinancialEvidenceService.verifiedAnswer(raw, financialContext);
                        saveAssistantMessage(conversation, verified);
                        return Flux.just(verified);
                    })
                    .doOnError(error -> log.error("AI response generation failed for conversation {}", conversationId, error));
        }

        StringBuilder responseBuilder = new StringBuilder();
        return chatClient.prompt(prompt).stream().content()
                .doOnNext(responseBuilder::append)
                .doOnComplete(() -> saveAssistantMessage(conversation, responseBuilder.toString()))
                .doOnError(error -> log.error("AI response streaming failed for conversation {}", conversationId, error));
    }

    private Conversation getOwnedConversation(UUID conversationId, String customerId) {
        if (customerId == null || customerId.isBlank()) {
            throw new AccessDeniedException("A customer identity is required");
        }
        return conversationRepository.findByIdAndCustomerId(conversationId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found"));
    }

    private Message createMessage(Conversation conversation, MessageRole role, String content) {
        Message message = new Message();
        message.setConversation(conversation);
        message.setRole(role);
        message.setContent(content);
        message.setCreatedAt(Instant.now());
        return message;
    }

    @Transactional
    public void saveAssistantMessage(Conversation conversation, String content) {
        messageRepository.save(createMessage(conversation, MessageRole.ASSISTANT, content));
    }

    private String generateConversationTitle(String message) {
        String title = message.replaceAll("\\s+", " ").trim();
        if (title.length() <= CONVERSATION_TITLE_MAX_LENGTH) {
            return title;
        }
        String truncated = title.substring(0, CONVERSATION_TITLE_MAX_LENGTH - 3);
        int lastSpace = truncated.lastIndexOf(' ');
        if (lastSpace > 0) {
            truncated = truncated.substring(0, lastSpace);
        }
        return truncated + "...";
    }
}