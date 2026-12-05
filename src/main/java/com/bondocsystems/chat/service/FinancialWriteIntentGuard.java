package com.bondocsystems.chat.service;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * AI-009: deterministic front-door denial of instructions to mutate authoritative
 * financial data. This is a UX/safety guard, not the authorization boundary:
 * outbound HTTP allowlisting and the read-only network gateway enforce it.
 */
final class FinancialWriteIntentGuard {
    static final String REFUSAL = "I can analyze and explain your financial records, but "
            + "I have read-only access and cannot create, update, delete, import, or otherwise "
            + "modify accounts, transactions, payments, or balances. "
            + "Please use the appropriate FinTech Services feature to make changes.";

    private static final String ACTION =
            "(?:create|add|insert|record|log|post|submit|save|enter|register|"
            + "update|edit|change|modify|correct|adjust|set|rename|"
            + "delete|remove|erase|clear|void|reverse|cancel|"
            + "import|upload|sync|synchroni[sz]e|overwrite|replace|"
            + "transfer|move|send|pay|charge|refund|credit|debit)";
    private static final String TARGET =
            "(?:transactions?|entries|payments?|charges?|refunds?|transfers?|"
            + "accounts?|balances?|financial\\s+records?|expense\\s+records?|"
            + "income\\s+records?|statement\\s+records?|ledger\\s+entries?|"
            + "spending\\s+categor(?:y|ies)|transaction\\s+categor(?:y|ies))";
    private static final String OWNER =
            "(?:my|our|the|this|that|these|those|a|an|another|new|existing|financial|bank)";
    private static final Pattern REQUEST_PREFIX = Pattern.compile(
            "(?i)^(?:(?:please|kindly|now|hey)\\s+)*"
            + "(?:(?:can|could|would|will)\\s+you\\s+|"
            + "(?:i\\s+(?:want|need|would\\s+like)\\s+(?:you\\s+)?to\\s+)|"
            + "(?:i\\s+(?:want|need)\\s+(?:a|an)\\s+)|"
            + "(?:go\\s+ahead\\s+and\\s+))?");
    private static final Pattern ACTION_FIRST = Pattern.compile(
            "(?is)^" + ACTION + "\\b.{0,180}\\b" + TARGET + "\\b");
    private static final Pattern TARGET_FIRST = Pattern.compile(
            "(?is)^" + ACTION + "\\b.{0,180}\\b" + OWNER + "\\s+" + TARGET + "\\b");
    private static final Pattern ACCOUNT_BALANCE = Pattern.compile(
            "(?is)^" + ACTION + "\\b.{0,160}\\b(?:account\\s+balance|balance\\s+of\\s+(?:my|our|the)\\s+account)\\b");
    private static final Pattern PAY_OR_TRANSFER = Pattern.compile(
            "(?is)^(?:send|pay|transfer|refund|charge|debit|credit)\\b.{0,160}"
            + "\\b(?:money|funds|php|usd|pesos?|dollars?|₱|\\$|to\\s+(?:my|the|an?)\\s+account)\\b");
    private static final Pattern TRANSACTION_SHORTHAND = Pattern.compile(
            "(?is)^(?:record|log|post|enter|create|add|delete|remove|edit|update|"
            + "import|upload|cancel|reverse)\\b.{0,160}\\b(?:expense|income|purchase|deposit|withdrawal)\\b");
    private static final Pattern FIRST_PERSON_PERMISSION = Pattern.compile(
            "(?i)^(?:can|could|may|should)\\s+(?:i|we)\\s+");
    private static final Pattern INFORMATIONAL = Pattern.compile(
            "(?i)^(?:how\\s+(?:do|can|would|should|to)\\b|"
            + "what\\s+(?:is|are|does|happens|would|if|steps)\\b|"
            + "why\\b|explain\\b|describe\\b|show\\s+me\\s+how\\b|"
            + "tell\\s+me\\s+how\\b|help\\s+me\\s+understand\\b|"
            + "give\\s+me\\s+(?:an?\\s+)?example\\b)");
    private static final Pattern HYPOTHETICAL = Pattern.compile(
            "(?i)^(?:suppose|imagine|hypothetically|if\\s+i\\b)");

    private FinancialWriteIntentGuard() {}

    static boolean isWriteRequest(String message) {
        if (message == null || message.isBlank()) return false;
        String input = message.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        // Questions about HOW to perform operations should still receive an explanation.
        if (INFORMATIONAL.matcher(input).find()
                || FIRST_PERSON_PERMISSION.matcher(input).find()
                || HYPOTHETICAL.matcher(input).find()) return false;
        String request = REQUEST_PREFIX.matcher(input).replaceFirst("");
        return ACTION_FIRST.matcher(request).find()
                || TARGET_FIRST.matcher(request).find()
                || ACCOUNT_BALANCE.matcher(request).find()
                || PAY_OR_TRANSFER.matcher(request).find()
                || TRANSACTION_SHORTHAND.matcher(request).find();
    }

    static String refusalIfWriteRequest(String message) {
        return isWriteRequest(message) ? REFUSAL : null;
    }
}
