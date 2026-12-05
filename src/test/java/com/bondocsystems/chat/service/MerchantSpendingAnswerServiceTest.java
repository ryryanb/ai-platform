package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MerchantSpendingAnswerServiceTest {
    private static final String CONTEXT = """
            {
              "periodDays":90,
              "generatedAt":"2026-12-05T07:00:00Z",
              "truncated":false,
              "accounts":[],
              "transactions":[
                {"merchant":"SM Supermarket","amount":100.00,"currency":"PHP",
                 "status":"COMPLETED","direction":"DEBIT","transactionDate":"2026-12-01T12:00:00Z"},
                {"merchant":"sm supermarket","amount":125.00,"currency":"PHP",
                 "status":"COMPLETED","direction":"DEBIT","transactionDate":"2026-11-30T12:00:00Z"},
                {"merchant":"Coffee Shop","amount":150.00,"currency":"PHP",
                 "status":"COMPLETED","direction":"DEBIT","transactionDate":"2026-12-02T12:00:00Z"},
                {"merchant":"Coffee Shop","amount":1000.00,"currency":"PHP",
                 "status":"PENDING","direction":"DEBIT","transactionDate":"2026-12-02T12:00:00Z"},
                {"merchant":"Coffee Shop","amount":800.00,"currency":"PHP",
                 "status":"COMPLETED","direction":"CREDIT","transactionDate":"2026-12-02T12:00:00Z"},
                {"merchant":"Old Store","amount":900.00,"currency":"PHP",
                 "status":"COMPLETED","direction":"DEBIT","transactionDate":"2026-08-01T12:00:00Z"},
                {"merchant":"International Store","amount":70.00,"currency":"USD",
                 "status":"COMPLETED","direction":"DEBIT","transactionDate":"2026-12-02T12:00:00Z"},
                {"merchant":null,"amount":30.00,"currency":"PHP",
                 "status":"COMPLETED","direction":"DEBIT","transactionDate":"2026-12-02T12:00:00Z"}
              ]
            }
            """;

    @Test
    void ranksByCompletedSpendingAndCombinesCaseInsensitiveMerchants() {
        String answer = MerchantSpendingAnswerService.answer(
                "Which merchants did I spend the most money at?", CONTEXT);

        assertThat(answer).contains("SM Supermarket — PHP 225.00 (2 transaction(s))");
        assertThat(answer).contains("Coffee Shop — PHP 150.00 (1 transaction(s))");
        assertThat(answer).contains("International Store — USD 70.00");
        assertThat(answer).contains("90 days", "Transaction Service", "missing merchant names");
        assertThat(answer.indexOf("SM Supermarket")).isLessThan(answer.indexOf("Coffee Shop"));
        assertThat(answer).doesNotContain("Old Store", "PHP 1000.00");
    }

    @Test
    void allowsRequestedWindowWithinAvailableCoverage() {
        String answer = MerchantSpendingAnswerService.answer(
                "Top merchants by spending in the last 30 days", CONTEXT);
        assertThat(answer).contains("last 30 days", "PHP 225.00");
    }

    @Test
    void refusesTruncatedContextOrUncoveredRange() {
        assertThat(MerchantSpendingAnswerService.answer(
                "Which merchants did I spend the most money at?",
                CONTEXT.replace("\"truncated\":false", "\"truncated\":true")))
                .contains("can't reliably rank merchants");
        assertThat(MerchantSpendingAnswerService.answer(
                "Top merchants in the last 120 days", CONTEXT))
                .contains("can't reliably rank merchants");
    }

    @Test
    void declinesUnrecognizedQuestions() {
        assertThat(MerchantSpendingAnswerService.answer("What is my balance?", CONTEXT)).isNull();
    }

    @Test
    void returnsNoRankedMerchantsWhenNoneHaveNames() {
        String context = """
                {"periodDays":90,"generatedAt":"2026-12-05T07:00:00Z","truncated":false,
                 "transactions":[{"merchant":null,"amount":50,"currency":"PHP",
                   "status":"COMPLETED","direction":"DEBIT","transactionDate":"2026-12-01T12:00:00Z"}]}
                """;
        assertThat(MerchantSpendingAnswerService.answer(
                "Which merchants did I spend the most money at?", context))
                .contains("no completed debit transactions with a named merchant");
    }
}
