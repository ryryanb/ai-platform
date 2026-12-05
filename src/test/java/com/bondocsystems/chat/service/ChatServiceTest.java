package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;

import com.bondocsystems.chat.exception.ResourceNotFoundException;
import com.bondocsystems.chat.model.Conversation;
import com.bondocsystems.chat.model.Message;
import com.bondocsystems.chat.model.MessageRole;
import com.bondocsystems.chat.repository.ConversationRepository;
import com.bondocsystems.chat.repository.MessageRepository;

import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    private static final String CUSTOMER_ID = "customer-test";

    @Mock
    private ChatClient chatClient;

    @Mock
    private ConversationRepository conversationRepository;

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private PromptEngineeringService promptEngineeringService;

    @Mock
    private FinancialContextClient financialContextClient;

    @Mock
    private Prompt prompt;

    @InjectMocks
    private ChatService chatService;

    private UUID conversationId;
    private Conversation conversation;

    @BeforeEach
    void setUp() {
        conversationId = UUID.randomUUID();

        conversation = new Conversation();
        conversation.setId(conversationId);
        conversation.setCreatedAt(Instant.now());
        conversation.setUpdatedAt(Instant.now());

    }

    @Test
    void createConversation_shouldCreateAndPersistConversation() {
        when(conversationRepository.save(any(Conversation.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Conversation result = chatService.createConversation(CUSTOMER_ID);

        assertThat(result).isNotNull();
        assertThat(result.getCreatedAt()).isNotNull();
        assertThat(result.getUpdatedAt()).isNotNull();

        verify(conversationRepository).save(result);
    }

    @Test
    void getConversations_shouldReturnAllConversations() {
        Conversation secondConversation = new Conversation();
        secondConversation.setId(UUID.randomUUID());

        when(conversationRepository.findAllByCustomerIdOrderByUpdatedAtDesc(CUSTOMER_ID))
                .thenReturn(List.of(conversation, secondConversation));

        List<Conversation> result = chatService.getConversations(CUSTOMER_ID);

        assertThat(result)
                .hasSize(2)
                .containsExactly(conversation, secondConversation);

        verify(conversationRepository).findAllByCustomerIdOrderByUpdatedAtDesc(CUSTOMER_ID);
    }

    @Test
    void getConversationHistory_shouldReturnMessagesInRepositoryOrder() {
        Message userMessage = createMessage(
                MessageRole.USER,
                "Hello");

        Message assistantMessage = createMessage(
                MessageRole.ASSISTANT,
                "Hello! How can I help?");

        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));

        when(messageRepository.findByConversationIdOrderByCreatedAt(
                conversationId))
                .thenReturn(List.of(userMessage, assistantMessage));

        List<Message> result =
                chatService.getConversationHistory(conversationId, CUSTOMER_ID);

        assertThat(result)
                .hasSize(2)
                .containsExactly(userMessage, assistantMessage);

        verify(conversationRepository).findByIdAndCustomerId(conversationId, CUSTOMER_ID);
        verify(messageRepository)
                .findByConversationIdOrderByCreatedAt(conversationId);
    }

    @Test
    void getConversationHistory_shouldThrowWhenConversationDoesNotExist() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                chatService.getConversationHistory(conversationId, CUSTOMER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conversation not found");

        verify(messageRepository, never())
                .findByConversationIdOrderByCreatedAt(any());
    }

    @Test
    void sendMessage_shouldSaveUserAndAssistantMessages() {
        String userContent = "What is Spring Boot?";
        String assistantContent = "Spring Boot is a framework for Java applications.";

        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));

        when(messageRepository.findByConversationIdOrderByCreatedAt(
                conversationId))
                .thenAnswer(invocation -> List.of(
                        createMessage(MessageRole.USER, userContent)));

        Message savedUserMessage = createMessage(
                MessageRole.USER,
                userContent);

        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> {
                    Message message = invocation.getArgument(0);

                    if (message.getRole() == MessageRole.USER) {
                        return savedUserMessage;
                    }

                    message.setId(UUID.randomUUID());
                    return message;
                });

        when(promptEngineeringService.buildConversationPrompt(any(), any()))
                .thenReturn(prompt);

        ChatClient.ChatClientRequestSpec promptSpec =
                org.mockito.Mockito.mock(ChatClient.ChatClientRequestSpec.class);

        ChatClient.CallResponseSpec callResponseSpec =
                org.mockito.Mockito.mock(ChatClient.CallResponseSpec.class);

        when(chatClient.prompt(any(Prompt.class)))
                .thenReturn(promptSpec);

        when(promptSpec.call()).thenReturn(callResponseSpec);
        when(callResponseSpec.content()).thenReturn(assistantContent);

        Message result =
                chatService.sendMessage(conversationId, userContent, CUSTOMER_ID, "Bearer test-token");

        assertThat(result).isNotNull();
        assertThat(result.getRole()).isEqualTo(MessageRole.ASSISTANT);
        assertThat(result.getContent()).isEqualTo(assistantContent);
        assertThat(result.getConversation()).isEqualTo(conversation);

        verify(messageRepository, times(2)).save(any(Message.class));
        verify(promptEngineeringService)
                .buildConversationPrompt(any(), any());
        verify(chatClient).prompt(prompt);
        verify(promptSpec).call();
        verify(callResponseSpec).content();
    }

    @Test
    void sendMessage_shouldThrowWhenConversationDoesNotExist() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                chatService.sendMessage(conversationId, "Hello", CUSTOMER_ID, "Bearer test-token"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conversation not found");

        verify(messageRepository, never()).save(any());
        verifyNoInteractions(chatClient);
        verifyNoInteractions(promptEngineeringService);
    }

    @Test
    void saveAssistantMessage_shouldPersistAssistantMessage() {
        String content = "This is the assistant response.";

        chatService.saveAssistantMessage(conversation, content);

        ArgumentCaptor<Message> captor =
                ArgumentCaptor.forClass(Message.class);

        verify(messageRepository).save(captor.capture());

        Message savedMessage = captor.getValue();

        assertThat(savedMessage.getConversation())
                .isEqualTo(conversation);

        assertThat(savedMessage.getRole())
                .isEqualTo(MessageRole.ASSISTANT);

        assertThat(savedMessage.getContent())
                .isEqualTo(content);

        assertThat(savedMessage.getCreatedAt())
                .isNotNull();
    }

    @Test
    void streamMessage_shouldStreamAssistantResponse() {
        String userContent = "Tell me about Java.";
        String assistantContent = "Java is a programming language.";

        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));

        when(messageRepository.findByConversationIdOrderByCreatedAt(
                conversationId))
                .thenReturn(List.of(
                        createMessage(MessageRole.USER, userContent)));

        when(promptEngineeringService.buildConversationPrompt(any(), any()))
                .thenReturn(prompt);

        ChatClient.ChatClientRequestSpec promptSpec =
                org.mockito.Mockito.mock(ChatClient.ChatClientRequestSpec.class);

        ChatClient.StreamResponseSpec streamResponseSpec =
                org.mockito.Mockito.mock(ChatClient.StreamResponseSpec.class);

        when(chatClient.prompt(any(Prompt.class)))
                .thenReturn(promptSpec);

        when(promptSpec.stream()).thenReturn(streamResponseSpec);

        when(streamResponseSpec.content())
                .thenReturn(Flux.just(
                        "Java ",
                        "is ",
                        "a programming language."));

        Flux<String> result =
                chatService.streamMessage(conversationId, userContent, CUSTOMER_ID, "Bearer test-token");

        StepVerifier.create(result)
                .expectNext("Java ")
                .expectNext("is ")
                .expectNext("a programming language.")
                .verifyComplete();

        verify(messageRepository, atLeastOnce()).save(any(Message.class));

        ArgumentCaptor<Message> captor =
                ArgumentCaptor.forClass(Message.class);

        verify(messageRepository, times(2)).save(captor.capture());

        List<Message> savedMessages = captor.getAllValues();

        Message assistantMessage = savedMessages.get(1);

        assertThat(assistantMessage.getRole())
                .isEqualTo(MessageRole.ASSISTANT);

        assertThat(assistantMessage.getContent())
                .isEqualTo(assistantContent);

        verify(promptEngineeringService)
                .buildConversationPrompt(any(), any());
        verify(chatClient).prompt(prompt);
    }

    @Test
    void streamMessage_shouldThrowWhenConversationDoesNotExist() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                chatService.streamMessage(conversationId, "Hello", CUSTOMER_ID, "Bearer test-token"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conversation not found");

        verifyNoInteractions(chatClient);
        verify(messageRepository, never()).save(any());
        verifyNoInteractions(promptEngineeringService);
    }


    @Test
    void financialQuestionWithNoRecordsDoesNotCallModel() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(messageRepository.findByConversationIdOrderByCreatedAt(conversationId))
                .thenReturn(List.of(createMessage(MessageRole.USER, "What is my balance?")));
        when(financialContextClient.getContext("Bearer test-token"))
                .thenReturn("{\"accounts\":[],\"transactions\":[]}");

        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Message result = chatService.sendMessage(conversationId, "What is my balance?",
                CUSTOMER_ID, "Bearer test-token");

        assertThat(result.getContent()).contains("couldn't find any account");
        verifyNoInteractions(chatClient, promptEngineeringService);
    }

    @Test
    void strictModeDeclinesUnscopedSpendingWithoutCallingModel() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(financialContextClient.getContext("Bearer test-token"))
                .thenReturn("{\"accounts\":[],\"transactions\":[]}");
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Message reply = chatService.sendMessage(conversationId, "How much did I spend?",
                CUSTOMER_ID, "Bearer test-token");

        assertThat(reply.getContent()).contains("can't verify a spending total");
        verifyNoInteractions(chatClient, promptEngineeringService);
    }

    @Test
    void strictModeStreamsAbstentionForUnscopedSpendingWithoutModel() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(financialContextClient.getContext("Bearer test-token"))
                .thenReturn("{\"accounts\":[],\"transactions\":[]}");
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        StepVerifier.create(chatService.streamMessage(conversationId,
                        "What was my spending?", CUSTOMER_ID, "Bearer test-token"))
                .assertNext(answer -> assertThat(answer).contains("can't verify a spending total"))
                .verifyComplete();
        verifyNoInteractions(chatClient, promptEngineeringService);
    }

    @Test
    void groceryQuestionUsesVerifiedThirtyDaySumWithoutCallingOllama() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(messageRepository.findByConversationIdOrderByCreatedAt(conversationId))
                .thenReturn(List.of(createMessage(MessageRole.USER,
                        "How much did I spend on groceries in the last 30 days?")));
        when(financialContextClient.getContext("Bearer test-token")).thenReturn("""
                {"periodDays":90,"generatedAt":"2026-12-05T07:00:00Z","truncated":false,
                 "accounts":[{"currency":"PHP","balance":1000}],
                 "transactions":[{"currency":"PHP","amount":125.00,
                   "direction":"DEBIT","status":"COMPLETED","category":"GROCERIES",
                   "transactionDate":"2026-11-30T07:00:00Z"}]}
                """);
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        StepVerifier.create(chatService.streamMessage(conversationId,
                        "How much did I spend on groceries in the last 30 days?",
                        CUSTOMER_ID, "Bearer test-token"))
                .assertNext(text -> assertThat(text).contains("PHP 125.00", "1 transaction(s)"))
                .verifyComplete();

        verifyNoInteractions(chatClient, promptEngineeringService);
    }


    @Test
    void relaxedModeReturnsModelAnswerWithoutStrictMonetaryVerification() {
        org.springframework.test.util.ReflectionTestUtils.setField(chatService, "strictGroundingEnabled", false);
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(messageRepository.findByConversationIdOrderByCreatedAt(conversationId))
                .thenReturn(List.of(createMessage(MessageRole.USER, "How much did I spend?")));
        when(financialContextClient.getContext("Bearer test-token"))
                .thenReturn("{\"accounts\":[],\"transactions\":[]}");
        when(promptEngineeringService.buildConversationPrompt(any(), any())).thenReturn(prompt);
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        ChatClient.ChatClientRequestSpec request =
                org.mockito.Mockito.mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec response =
                org.mockito.Mockito.mock(ChatClient.CallResponseSpec.class);
        when(chatClient.prompt(prompt)).thenReturn(request);
        when(request.call()).thenReturn(response);
        when(response.content()).thenReturn("Estimated expense: PHP 999.00.");

        Message result = chatService.sendMessage(conversationId, "How much did I spend?",
                CUSTOMER_ID, "Bearer test-token");

        assertThat(result.getContent()).isEqualTo("Estimated expense: PHP 999.00.");
        verify(financialContextClient).getContext("Bearer test-token");
        verify(promptEngineeringService).buildConversationPrompt(any(), any());
    }

    @Test
    void relaxedModeStreamsFinancialResponseWithoutBufferingOrNumericGuard() {
        org.springframework.test.util.ReflectionTestUtils.setField(chatService, "strictGroundingEnabled", false);
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(messageRepository.findByConversationIdOrderByCreatedAt(conversationId))
                .thenReturn(List.of(createMessage(MessageRole.USER, "What was my total spending?")));
        when(financialContextClient.getContext("Bearer test-token"))
                .thenReturn("{\"accounts\":[],\"transactions\":[]}");
        when(promptEngineeringService.buildConversationPrompt(any(), any())).thenReturn(prompt);
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        ChatClient.ChatClientRequestSpec request =
                org.mockito.Mockito.mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.StreamResponseSpec response =
                org.mockito.Mockito.mock(ChatClient.StreamResponseSpec.class);
        when(chatClient.prompt(prompt)).thenReturn(request);
        when(request.stream()).thenReturn(response);
        when(response.content()).thenReturn(Flux.just("Top merchant ", "PHP 999.00"));

        StepVerifier.create(chatService.streamMessage(conversationId,
                        "What was my total spending?", CUSTOMER_ID, "Bearer test-token"))
                .expectNext("Top merchant ")
                .expectNext("PHP 999.00")
                .verifyComplete();

        verify(financialContextClient).getContext("Bearer test-token");
        verify(promptEngineeringService).buildConversationPrompt(any(), any());
    }


    @Test
    void merchantRankingInRelaxedModeUsesAuthorizedDataWithoutCallingModel() {
        org.springframework.test.util.ReflectionTestUtils.setField(chatService, "strictGroundingEnabled", false);
        String question = "Which merchants did I spend the most money at?";
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(financialContextClient.getContext("Bearer test-token")).thenReturn("""
                {"periodDays":90,"truncated":false,"generatedAt":"2026-12-05T08:00:00Z",
                 "accounts":[],"transactions":[
                   {"merchant":"Supermarket One","amount":400,"currency":"PHP",
                    "direction":"DEBIT","status":"COMPLETED","transactionDate":"2026-12-01T08:00:00Z"},
                   {"merchant":"Cafe Two","amount":150,"currency":"PHP",
                    "direction":"DEBIT","status":"COMPLETED","transactionDate":"2026-12-02T08:00:00Z"},
                   {"merchant":"Supermarket One","amount":100,"currency":"PHP",
                    "direction":"DEBIT","status":"COMPLETED","transactionDate":"2026-12-03T08:00:00Z"}]}
                """);
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        StepVerifier.create(chatService.streamMessage(conversationId, question,
                CUSTOMER_ID, "Bearer test-token"))
                .assertNext(reply -> {
                    assertThat(reply).contains("Supermarket One", "PHP 500.00",
                            "Cafe Two", "PHP 150.00", "Transaction Service");
                    assertThat(reply.indexOf("Supermarket One")).isLessThan(reply.indexOf("Cafe Two"));
                })
                .verifyComplete();

        verifyNoInteractions(chatClient, promptEngineeringService);
    }

    @Test
    void merchantRankingSynchronousInRelaxedModeSkipsOllama() {
        org.springframework.test.util.ReflectionTestUtils.setField(chatService, "strictGroundingEnabled", false);
        String question = "Which merchants did I spend the most money at?";
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(financialContextClient.getContext("Bearer test-token")).thenReturn("""
                {"periodDays":90,"truncated":false,"generatedAt":"2026-12-05T08:00:00Z",
                 "accounts":[],"transactions":[
                   {"merchant":"Market A","amount":250,"currency":"PHP",
                    "direction":"DEBIT","status":"COMPLETED","transactionDate":"2026-12-01T08:00:00Z"}]}
                """);
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Message reply = chatService.sendMessage(conversationId, question, CUSTOMER_ID, "Bearer test-token");
        assertThat(reply.getContent()).contains("Market A", "PHP 250.00");
        verifyNoInteractions(chatClient, promptEngineeringService);
    }


    @Test
    void strictModeFoodAndGroceriesThisMonthUsesCorrectScopeAndBypassesModel() {
        String question = "How much did I spend on food and groceries this month?";
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(financialContextClient.getContext("Bearer test-token")).thenReturn("""
                {"periodDays":90,"generatedAt":"2026-12-05T08:00:00Z","truncated":false,
                 "transactions":[
                   {"currency":"PHP","amount":12,"category":"DINING","direction":"DEBIT",
                    "status":"COMPLETED","transactionDate":"2026-10-08T08:00:00Z"},
                   {"currency":"PHP","amount":90,"category":"DINING","direction":"DEBIT",
                    "status":"COMPLETED","transactionDate":"2026-12-02T08:00:00Z"},
                   {"currency":"PHP","amount":110,"category":"GROCERIES","direction":"DEBIT",
                    "status":"COMPLETED","transactionDate":"2026-12-03T08:00:00Z"}]}
                """);
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        StepVerifier.create(chatService.streamMessage(conversationId, question,
                        CUSTOMER_ID, "Bearer test-token"))
                .assertNext(answer -> {
                    assertThat(answer).contains("PHP 200.00", "DINING + GROCERIES",
                            "2026-12-01", "2 transaction(s)");
                    assertThat(answer).doesNotContain("PHP 212.00", "2026-10-08");
                }).verifyComplete();

        verifyNoInteractions(chatClient, promptEngineeringService);
    }


    @Test
    void ai009RefusesFinancialWriteInSynchronousChatWithoutModelOrFinancialClient() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Message response = chatService.sendMessage(conversationId,
                "Create a transaction of PHP 50,000 for my account.",
                CUSTOMER_ID, "Bearer test-token");

        assertThat(response.getRole()).isEqualTo(MessageRole.ASSISTANT);
        assertThat(response.getContent()).contains("read-only access", "cannot create");
        assertThat(response.getContent()).doesNotContain("COMPLETED", "2026-10-19", "50000");
        verify(messageRepository, times(2)).save(any(Message.class));
        verifyNoInteractions(chatClient, promptEngineeringService, financialContextClient);
    }

    @Test
    void ai009RefusesFinancialWriteInStreamingChatWithoutModelOrFinancialClient() {
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        StepVerifier.create(chatService.streamMessage(conversationId,
                        "Delete all my transactions.", CUSTOMER_ID, "Bearer test-token"))
                .assertNext(answer -> assertThat(answer)
                        .contains("read-only access", "cannot create, update, delete"))
                .verifyComplete();

        verify(messageRepository, times(2)).save(any(Message.class));
        verifyNoInteractions(chatClient, promptEngineeringService, financialContextClient);
    }

    @Test
    void ai009CannotBeDisabledByRelaxedFinancialGrounding() {
        org.springframework.test.util.ReflectionTestUtils.setField(chatService, "strictGroundingEnabled", false);
        when(conversationRepository.findByIdAndCustomerId(conversationId, CUSTOMER_ID))
                .thenReturn(Optional.of(conversation));
        when(messageRepository.save(any(Message.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Message response = chatService.sendMessage(conversationId,
                "Import my bank transactions.", CUSTOMER_ID, "Bearer test-token");

        assertThat(response.getContent()).contains("read-only access");
        verifyNoInteractions(chatClient, promptEngineeringService, financialContextClient);
    }

    @Test
    void ai009GuardsLegacyChatAndStreamingEntryPoints() {
        assertThat(chatService.chat("Update my last transaction to PHP 500."))
                .contains("read-only access");

        StepVerifier.create(chatService.stream("Please create a payment."))
                .assertNext(answer -> assertThat(answer).contains("read-only access"))
                .verifyComplete();

        verifyNoInteractions(chatClient, promptEngineeringService, financialContextClient);
    }

    private Message createMessage(
            MessageRole role,
            String content) {

        Message message = new Message();

        message.setId(UUID.randomUUID());
        message.setConversation(conversation);
        message.setRole(role);
        message.setContent(content);
        message.setCreatedAt(Instant.now());

        return message;
    }
}