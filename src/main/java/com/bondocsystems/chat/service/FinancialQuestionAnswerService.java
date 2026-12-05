package com.bondocsystems.chat.service;

/**
 * Strict-mode deterministic finance answers from authenticated Transaction Service
 * data. Unrecognized quantitative spending scopes fail closed without involving Ollama.
 */
final class FinancialQuestionAnswerService {
    private FinancialQuestionAnswerService() {}

    static String answer(String question, String context) {
        if (question == null) return null;
        String merchants = MerchantSpendingAnswerService.answer(question, context);
        return merchants != null ? merchants : ScopedSpendingAnswerService.answer(question, context);
    }
}
