package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ScopedSpendingAnswerServiceTest {
    private static final String SNAPSHOT = """
            {
              "periodDays":90,"periodStart":"2026-09-06T08:00:00Z",
              "generatedAt":"2026-12-05T08:00:00Z",
              "truncated":false,
              "transactions":[
                {"currency":"PHP","amount":200,"category":"GROCERIES","direction":"DEBIT",
                 "status":"COMPLETED","transactionDate":"2026-12-01T10:00:00Z"},
                {"currency":"PHP","amount":100,"category":"DINING","direction":"DEBIT",
                 "status":"COMPLETED","transactionDate":"2026-12-02T10:00:00Z"},
                {"currency":"PHP","amount":800,"category":"DINING","direction":"DEBIT",
                 "status":"COMPLETED","transactionDate":"2026-10-08T10:00:00Z"},
                {"currency":"PHP","amount":50,"category":"GROCERIES","direction":"DEBIT",
                 "status":"COMPLETED","transactionDate":"2026-11-30T10:00:00Z"},
                {"currency":"PHP","amount":10,"category":"GROCERIES","direction":"CREDIT",
                 "status":"COMPLETED","transactionDate":"2026-12-02T10:00:00Z"},
                {"currency":"PHP","amount":75,"category":"DINING","direction":"DEBIT",
                 "status":"PENDING","transactionDate":"2026-12-03T10:00:00Z"},
                {"currency":"USD","amount":25,"category":"GROCERIES","direction":"DEBIT",
                 "status":"COMPLETED","transactionDate":"2026-12-03T10:00:00Z"},
                {"currency":"PHP","amount":15,"category":"TRANSPORTATION","direction":"DEBIT",
                 "status":"COMPLETED","transactionDate":"2026-12-04T10:00:00Z"},
                {"currency":"PHP","amount":99,"category":"SHOPPING","direction":"DEBIT",
                 "status":"COMPLETED","transactionDate":"2026-12-05T10:00:00Z"}
              ]
            }
            """;

    @Test
    void combinesFoodAndGroceriesForThisMonthButExcludesOlderDining() {
        String answer = ScopedSpendingAnswerService.answer(
                "How much did I spend on food and groceries this month?", SNAPSHOT);
        assertThat(answer).contains("DINING + GROCERIES", "2026-12-01",
                "PHP 300.00", "USD 25.00", "3 transaction(s)", "Transaction Service");
        assertThat(answer).doesNotContain("PHP 800.00", "PHP 350.00");
    }

    @Test
    void supportsLastMonthWithCalendarMonthBoundaries() {
        String answer = ScopedSpendingAnswerService.answer(
                "What were my total groceries expenses last month?", SNAPSHOT);
        assertThat(answer).contains("NOVEMBER 2026", "2026-11-01", "2026-12-01",
                "PHP 50.00", "1 transaction(s)");
    }

    @Test
    void supportsRollingWindowAndSingleCategory() {
        String answer = ScopedSpendingAnswerService.answer(
                "How much did I spend on groceries in the last 30 days?", SNAPSHOT);
        assertThat(answer).contains("last 30 days", "PHP 250.00",
                "USD 25.00", "3 transaction(s)");
        assertThat(answer).doesNotContain("PHP 800.00");
    }

    @Test
    void supportsAllCategorySpendingWithoutMixingCurrencies() {
        String answer = ScopedSpendingAnswerService.answer(
                "What was my total spending this month?", SNAPSHOT);
        assertThat(answer).contains("all categories", "PHP 315.00",
                "USD 25.00", "4 transaction(s)", "currencies were not combined");
    }

    @Test
    void failsClosedForUnsupportedScopeAndUnknownCategories() {
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on food and groceries yesterday?", SNAPSHOT))
                .contains("can't verify a spending total");
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on electronics this month?", SNAPSHOT))
                .contains("can't verify a spending total");
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on groceries?", SNAPSHOT))
                .contains("can't verify a spending total");
        assertThat(ScopedSpendingAnswerService.answer(
                "What were my biggest expenses this month?", SNAPSHOT))
                .contains("can't verify a spending total");
        assertThat(ScopedSpendingAnswerService.answer(
                "What was my total spending this month and last month?", SNAPSHOT))
                .contains("can't verify a spending total");
    }

    @Test
    void declinesTruncationAndPeriodsOutsideCoverage() {
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on food this month?",
                SNAPSHOT.replace("\"truncated\":false", "\"truncated\":true")))
                .contains("can't calculate a reliable");
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on groceries in the last 120 days?", SNAPSHOT))
                .contains("can't calculate a reliable");
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on groceries last month?",
                SNAPSHOT.replace("2026-09-06T08:00:00Z", "2026-12-01T08:00:00Z")))
                .contains("can't calculate a reliable");
    }

    @Test
    void declinesMissingOrMalformedEligibleTransactionEvidence() {
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on groceries this month?",
                SNAPSHOT.replace("\"truncated\":false", "\"truncated\":true")))
                .contains("can't calculate a reliable");
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on groceries this month?",
                SNAPSHOT.replace("2026-12-01T10:00:00Z", "not-a-date")))
                .contains("can't calculate a reliable");
        assertThat(ScopedSpendingAnswerService.answer(
                "How much did I spend on groceries this month?",
                SNAPSHOT.replace("\"amount\":200", "\"amount\":\"unknown\"")))
                .contains("can't calculate a reliable");
    }

    @Test
    void nonSpendingQuestionsStillUseOtherHandlers() {
        assertThat(ScopedSpendingAnswerService.answer(
                "What is my account balance?", SNAPSHOT)).isNull();
        assertThat(ScopedSpendingAnswerService.answer(
                "Explain what spending categories mean", SNAPSHOT)).isNull();
    }

    @Test
    void reportsNoQualifyingDebitsWithoutInventingAmounts() {
        String result = ScopedSpendingAnswerService.answer(
                "How much did I spend on utilities this month?", SNAPSHOT);
        assertThat(result).contains("No completed debit transactions", "UTILITIES");
    }
}
