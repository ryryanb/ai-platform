package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;

import com.bondocsystems.chat.model.Message;
import com.bondocsystems.chat.model.MessageRole;

class AiPromptPrivacyFilterTest {
    private final PromptEngineeringService prompts = new PromptEngineeringService();

    @Test
    void stripsIdentifiersAndFreeTextFromOutboundFinancialContext() {
        String raw = """
                {
                  "periodDays":90,"transactionCount":1,"truncated":false,
                  "generatedAt":"2026-12-05T07:00:00Z",
                  "customerId":"private-customer",
                  "accounts":[{"id":"private-account","name":"My Main Account","institutionName":"Private Bank",
                    "currency":"PHP","balance":1050.75,"status":"ACTIVE","routingNumber":"123456789012"}],
                  "transactions":[{"id":"private-txn","accountId":"private-account",
                    "description":"Rent paid for person@example.com","merchant":"Sensitive Merchant",
                    "currency":"PHP","amount":120.50,"category":"GROCERIES",
                    "direction":"DEBIT","status":"COMPLETED",
                    "transactionDate":"2026-11-30T12:45:30Z",
                    "providerTransactionId":"plaid-private"}]
                }
                """;
        String safe = AiPromptPrivacyFilter.minimizeFinancialContext(raw);
        assertThat(safe).contains("\"balance\":1050.75", "\"amount\":120.50",
                "GROCERIES", "2026-11-30", "PHP");
        assertThat(safe).doesNotContain("private-account", "private-txn", "private-customer",
                "Private Bank", "My Main Account", "Sensitive Merchant",
                "person@example.com", "routingNumber", "2026-11-30T12:45:30Z", "plaid-private");

        Message message = new Message();
        message.setRole(MessageRole.USER);
        message.setContent("Please check private account");
        message.setCreatedAt(Instant.now());
        Prompt prompt = prompts.buildConversationPrompt(List.of(message), raw);
        String outbound = prompt.getInstructions().get(0).getText();
        assertThat(outbound).contains("1050.75");
        assertThat(outbound).doesNotContain("private-account", "Private Bank", "Sensitive Merchant");
    }

    @Test
    void redactsConversationHistoryAndCredentialsBeforeModelInference() {
        String input = "email person@example.com, accountNumber:12345678901234, "
                + "Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature "
                + "and customer 11111111-2222-3333-4444-555555555555";
        Message message = new Message();
        message.setRole(MessageRole.USER);
        message.setContent(input);
        Prompt prompt = prompts.buildConversationPrompt(List.of(message), "{}");
        String outbound = prompt.getInstructions().get(1).getText();
        assertThat(outbound).doesNotContain("person@example.com", "12345678901234",
                "eyJhbGciOiJIUzI1NiJ9", "11111111-2222-3333-4444-555555555555");
        assertThat(outbound).contains("[REDACTED]");
    }

    @Test
    void neverForwardsMalformedContextAsRawPrompt() {
        assertThat(AiPromptPrivacyFilter.minimizeFinancialContext("private data {")).isEqualTo("{}");
    }

    @Test
    void strictAi007ToggleDoesNotAffectMandatoryPromptPrivacyFilter() {
        // Filter is always called by PromptEngineeringService regardless of ChatService strict mode.
        String filtered = AiPromptPrivacyFilter.redactConversationMessage(
                "I can invest PHP 200, but my email is someone@example.com");
        assertThat(filtered).contains("PHP 200").doesNotContain("someone@example.com");
    }

    @Test
    void customCategoriesAreNotSentToTheModelVerbatim() {
        String minimized = AiPromptPrivacyFilter.minimizeFinancialContext("""
                {"transactions":[{"category":"Medical bills for Jane Smith",
                                   "currency":"PHP","amount":50.00}]}
                """);
        assertThat(minimized).contains("\"category\":\"OTHER\"")
                .doesNotContain("Jane Smith", "Medical bills");
    }
}
