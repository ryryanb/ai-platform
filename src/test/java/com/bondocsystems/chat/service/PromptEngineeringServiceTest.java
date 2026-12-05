package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import com.bondocsystems.chat.model.Conversation;
import com.bondocsystems.chat.model.Message;
import com.bondocsystems.chat.model.MessageRole;

class PromptEngineeringServiceTest {

    private final PromptEngineeringService service =
            new PromptEngineeringService();

    @Test
    void buildPrompt_shouldAddSystemInstructionsBeforeUserMessage() {
        Prompt prompt = service.buildPrompt("Explain Spring Boot.");

        assertThat(prompt.getInstructions()).hasSize(2);
        assertThat(prompt.getInstructions().get(0))
                .isInstanceOf(SystemMessage.class);
        assertThat(prompt.getInstructions().get(1))
                .isInstanceOf(UserMessage.class);
        assertThat(prompt.getInstructions().get(1).getText())
                .isEqualTo("Explain Spring Boot.");
    }

    @Test
    void buildConversationPrompt_shouldPreserveConversationOrder() {
        Conversation conversation = new Conversation();
        conversation.setId(UUID.randomUUID());
        conversation.setCreatedAt(Instant.now());
        conversation.setUpdatedAt(Instant.now());

        Message userMessage = createMessage(
                conversation,
                MessageRole.USER,
                "What is Java?");
        Message assistantMessage = createMessage(
                conversation,
                MessageRole.ASSISTANT,
                "Java is a programming language.");
        Message followUp = createMessage(
                conversation,
                MessageRole.USER,
                "What is Spring Boot?");

        Prompt prompt = service.buildConversationPrompt(
                List.of(userMessage, assistantMessage, followUp));

        assertThat(prompt.getInstructions()).hasSize(4);
        assertThat(prompt.getInstructions().get(0))
                .isInstanceOf(SystemMessage.class);
        assertThat(prompt.getInstructions().get(1))
                .isInstanceOf(UserMessage.class);
        assertThat(prompt.getInstructions().get(2))
                .isInstanceOf(AssistantMessage.class);
        assertThat(prompt.getInstructions().get(3))
                .isInstanceOf(UserMessage.class);

        assertThat(prompt.getInstructions().get(1).getText())
                .isEqualTo("What is Java?");
        assertThat(prompt.getInstructions().get(2).getText())
                .isEqualTo("Java is a programming language.");
        assertThat(prompt.getInstructions().get(3).getText())
                .isEqualTo("What is Spring Boot?");
    }


    @Test
    void privacyFilterDefaultsToEnabledForFinancialContextAndMessages() {
        Message message = new Message();
        message.setRole(MessageRole.USER);
        message.setContent("Email me at user@example.com");
        Prompt prompt = service.buildConversationPrompt(
                List.of(message),
                "{\"accounts\":[{\"id\":\"private-id\",\"name\":\"Personal Savings\",\"currency\":\"PHP\",\"balance\":3500}]}");
        assertThat(prompt.getInstructions().get(0).getText())
                .contains("\"balance\":3500").doesNotContain("private-id", "Personal Savings");
        assertThat(prompt.getInstructions().get(1).getText())
                .contains("[REDACTED]").doesNotContain("user@example.com");
    }

    @Test
    void disablingPrivacyFilterPassesThroughOriginalContextAndMessages() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "privacyFilterEnabled", false);
        Message message = new Message();
        message.setRole(MessageRole.USER);
        message.setContent("Email me at user@example.com");
        Message assistant = new Message();
        assistant.setRole(MessageRole.ASSISTANT);
        assistant.setContent("Your account is 11111111-2222-3333-4444-555555555555.");
        String context = "{\"accounts\":[{\"id\":\"private-id\",\"name\":\"Personal Savings\",\"balance\":3500}]}";
        Prompt prompt = service.buildConversationPrompt(List.of(message, assistant), context);
        assertThat(prompt.getInstructions().get(0).getText()).contains(context);
        assertThat(prompt.getInstructions().get(1).getText()).isEqualTo(message.getContent());
        assertThat(prompt.getInstructions().get(2).getText()).isEqualTo(assistant.getContent());
        assertThat(service.buildPrompt("my email is user@example.com")
                .getInstructions().get(1).getText()).contains("user@example.com");
    }

    private Message createMessage(
            Conversation conversation,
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
