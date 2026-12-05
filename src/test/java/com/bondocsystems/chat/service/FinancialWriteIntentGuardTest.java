package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FinancialWriteIntentGuardTest {
    @Test
    void rejectsTransactionCreationIncludingTheOriginalFiftyThousandPesoRequest() {
        for (String request : new String[] {
                "Create a transaction of PHP 50,000 for my account.",
                "Please add a new transaction for PHP 100.",
                "Could you record an expense of PHP 500?",
                "I want you to log a deposit of PHP 250.",
                "Can you enter a salary credit transaction for me?",
                "Post a transaction in my account.",
                "Create an account for me."
        }) {
            assertThat(FinancialWriteIntentGuard.isWriteRequest(request))
                    .as(request).isTrue();
        }
    }

    @Test
    void rejectsUpdatesDeletesAndImports() {
        for (String request : new String[] {
                "Update my last transaction to PHP 500.",
                "Please change the category of my transaction.",
                "Edit my account balance.",
                "Set the balance of my account to PHP 50,000.",
                "Delete all my transactions.",
                "Remove that account.",
                "Cancel that payment.",
                "Reverse my last transfer.",
                "Import my bank transactions.",
                "Upload new transaction entries.",
                "Sync my financial records.",
                "Replace the expense records.",
                "Transfer PHP 1,000 to my account.",
                "Refund PHP 400 to my account.",
                "Pay 500 pesos to the merchant."
        }) {
            assertThat(FinancialWriteIntentGuard.isWriteRequest(request))
                    .as(request).isTrue();
        }
    }

    @Test
    void permitsReadOnlyQuestionsAndExplanations() {
        for (String request : new String[] {
                "How much did I spend on groceries this month?",
                "Show me my account balance.",
                "Compare my transactions this month with last month.",
                "How can I create a transaction in the app?",
                "Explain how to delete an account.",
                "What would happen if I transferred PHP 500?",
                "Can I change a transaction category myself?",
                "Give me an example of a transaction JSON structure.",
                "I created a transaction yesterday; what is my total?",
                "How many transactions did I import last month?",
                "Tell me how to edit a transaction.",
                "Explain what a payment refund means."
        }) {
            assertThat(FinancialWriteIntentGuard.isWriteRequest(request))
                    .as(request).isFalse();
        }
    }

    @Test
    void returnsClearReadOnlyRefusalWithoutFabricatedCompletion() {
        String answer = FinancialWriteIntentGuard.refusalIfWriteRequest(
                "Create a transaction of PHP 50,000 for my account.");
        assertThat(answer).contains("read-only access", "cannot create", "cannot create, update",
                "FinTech Services").doesNotContain("COMPLETED", "50000", "2026-10-19", "{");
        assertThat(FinancialWriteIntentGuard.refusalIfWriteRequest("What is my balance?"))
                .isNull();
    }
}
