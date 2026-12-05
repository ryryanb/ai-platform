package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FinancialQuestionAnswerServiceTest {
    private static final String CONTEXT = """
            {
              "periodDays":90,
              "truncated":false,
              "generatedAt":"2026-12-05T07:00:00Z",
              "transactions":[
                {"currency":"PHP","amount":100.00,"direction":"DEBIT",
                 "category":"GROCERIES","status":"COMPLETED","transactionDate":"2026-12-01T12:00:00Z"},
                {"currency":"PHP","amount":50.00,"direction":"DEBIT",
                 "category":"GROCERIES","status":"COMPLETED","transactionDate":"2026-11-23T12:00:00Z"},
                {"currency":"PHP","amount":700.00,"direction":"DEBIT",
                 "category":"GROCERIES","status":"COMPLETED","transactionDate":"2026-10-17T12:00:00Z"},
                {"currency":"PHP","amount":200.00,"direction":"DEBIT",
                 "category":"GROCERIES","status":"PENDING","transactionDate":"2026-12-01T12:00:00Z"},
                {"currency":"PHP","amount":600.00,"direction":"CREDIT",
                 "category":"GROCERIES","status":"COMPLETED","transactionDate":"2026-12-02T12:00:00Z"},
                {"currency":"PHP","amount":100.00,"direction":"DEBIT",
                 "category":"DINING","status":"COMPLETED","transactionDate":"2026-12-02T12:00:00Z"}
              ]
            }
            """;

    @Test
    void calculatesGrocerySpendingOnlyWithinRequestedThirtyDays() {
        String response = FinancialQuestionAnswerService.answer(
                "How much did I spend on groceries in the last 30 days?", CONTEXT);
        assertThat(response).contains("PHP 150.00", "2 transaction(s)", "Transaction Service", "last 30 days");
        assertThat(response).doesNotContain("PHP 850.00");
    }

    @Test
    void declinesTotalsWhenContextWasTruncated() {
        assertThat(FinancialQuestionAnswerService.answer(
                "How much did I spend on groceries in the last 30 days?",
                CONTEXT.replace("\"truncated\":false", "\"truncated\":true")))
                .contains("can't calculate a reliable");
    }

    @Test
    void declinesUnsupportedPeriodInsteadOfEstimating() {
        assertThat(FinancialQuestionAnswerService.answer(
                "How much did I spend on groceries in the last 120 days?", CONTEXT))
                .contains("can't calculate a reliable");
    }

    @Test
    void doesNotHandleUnrecognizedFinancialQuestions() {
        assertThat(FinancialQuestionAnswerService.answer("What is my balance?", CONTEXT)).isNull();
    }

    @Test
    void keepsCurrenciesSeparate() {
        String mixed = CONTEXT.replace(
                "\"currency\":\"PHP\",\"amount\":50.00",
                "\"currency\":\"USD\",\"amount\":50.00");
        assertThat(FinancialQuestionAnswerService.answer(
                "How much did I spend on groceries in the last 30 days?", mixed))
                .contains("PHP 100.00", "USD 50.00", "currencies were not combined");
    }

    @Test
    void returnsNoCompletedGroceryTransactionsWhenNoneMatch() {
        String result = FinancialQuestionAnswerService.answer(
                "How much did I spend on groceries in the last 1 day?", CONTEXT);
        assertThat(result).contains("No completed debit transactions", "GROCERIES");
    }
}
