package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FinancialEvidenceServiceTest {
    private static final String CONTEXT = """
            {
              "periodDays": 90,
              "transactionCount": 3,
              "truncated": false,
              "accounts": [
                {"id":"account-1", "currency":"PHP", "balance":1500.00}
              ],
              "transactions": [
                {"id":"one","currency":"PHP","amount":100.00,"direction":"DEBIT",
                 "category":"GROCERIES","status":"COMPLETED"},
                {"id":"two","currency":"PHP","amount":50.00,"direction":"DEBIT",
                 "category":"GROCERIES","status":"COMPLETED"},
                {"id":"three","currency":"PHP","amount":200.00,"direction":"CREDIT",
                 "category":"OTHER","status":"PENDING"}
              ]
            }
            """;

    @Test
    void acceptsAmountsPresentInCustomerAccountAndCompletedTransactionTotals() {
        assertThat(FinancialEvidenceService.verifiedAnswer("Account balance: ₱1,500.00.", CONTEXT))
                .isEqualTo("Account balance: ₱1,500.00.");
        assertThat(FinancialEvidenceService.verifiedAnswer("Completed grocery expenses: PHP 150.00.", CONTEXT))
                .isEqualTo("Completed grocery expenses: PHP 150.00.");
        assertThat(FinancialEvidenceService.verifiedAnswer("Transaction: 100 PHP.", CONTEXT))
                .isEqualTo("Transaction: 100 PHP.");
    }

    @Test
    void rejectsMonetaryClaimsNotFoundInCustomerEvidence() {
        assertThat(FinancialEvidenceService.verifiedAnswer("You spent ₱9,999.00.", CONTEXT))
                .contains("couldn't verify");
        assertThat(FinancialEvidenceService.verifiedAnswer("USD 100.00", CONTEXT))
                .contains("couldn't verify");
    }

    @Test
    void refusesToInventFinancialFactsWhenContextIsEmptyOrMalformed() {
        assertThat(FinancialEvidenceService.missingDataAnswer(
                "What is my balance?", "{\"accounts\":[],\"transactions\":[]}"))
                .contains("couldn't find");
        assertThat(FinancialEvidenceService.missingDataAnswer(
                "How much did I spend?", "garbled"))
                .contains("couldn't find");
        assertThat(FinancialEvidenceService.missingDataAnswer(
                "Explain virtual threads.", CONTEXT))
                .isNull();
    }

    @Test
    void guardsAgainstAmountWithoutCorrespondingCurrencyEvidence() {
        assertThat(FinancialEvidenceService.verifiedAnswer("₱100.00", CONTEXT))
                .isEqualTo("₱100.00");
        assertThat(FinancialEvidenceService.verifiedAnswer("USD 1,500.00", CONTEXT))
                .contains("couldn't verify");
    }

    @Test
    void declinesSpendingQuestionsWhenOnlyAccountsExist() {
        assertThat(FinancialEvidenceService.missingDataAnswer(
                "How much did I spend on groceries?",
                "{\"accounts\":[{\"currency\":\"PHP\",\"balance\":100}],\"transactions\":[]}"))
                .contains("no transactions");
    }

    @Test
    void declinesBalanceQuestionsWhenOnlyTransactionsExist() {
        assertThat(FinancialEvidenceService.missingDataAnswer(
                "What is my balance?",
                "{\"accounts\":[],\"transactions\":[{\"currency\":\"PHP\",\"amount\":100}]}"))
                .contains("don't have account records");
    }
}
