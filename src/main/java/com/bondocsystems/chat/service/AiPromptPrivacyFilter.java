package com.bondocsystems.chat.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Optional, default-enabled outbound-model privacy boundary. Does not modify the authoritative
 * financial snapshot used for local deterministic calculations and verification.
 */
final class AiPromptPrivacyFilter {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String REDACTED = "[REDACTED]";
    private static final Pattern JWT = Pattern.compile(
            "(?i)\\bBearer\\s+[a-z0-9._~+/-]+={0,2}");
    private static final Pattern JWT_COMPACT = Pattern.compile(
            "\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\b");
    private static final Pattern EMAIL = Pattern.compile(
            "(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");
    private static final Pattern UUID = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    private static final Pattern IBAN = Pattern.compile(
            "(?i)\\b[A-Z]{2}\\d{2}(?:[ ]?[A-Z0-9]){11,30}\\b");
    private static final Pattern LABELED_SECRET = Pattern.compile(
            "(?i)\\b(password|passcode|pin|api[_ -]?key|secret|access[_ -]?token|account[_ -]?(?:number|no)|card[_ -]?(?:number|no)|cvv|cvc)\\s*[:=]\\s*[^,\\s;]+");
    private static final Pattern LONG_NUMBER = Pattern.compile(
            "(?<![A-Za-z0-9])(?:\\d[ -]?){11,18}\\d(?![A-Za-z0-9])");
    private static final Pattern PHONE = Pattern.compile(
            "(?<![A-Za-z0-9])(?:\\+?63|0)9\\d{9}(?!\\d)");
    private static final Pattern JSON_SECRET = Pattern.compile(
            "(?i)(\"(?:password|passcode|pin|apiKey|accessToken|accountNumber|cardNumber|cvv|cvc|secret)\"\\s*:\\s*\")[^\"]*\"");
    private static final int MAX_HISTORY_MESSAGE = 4000;
    private static final Set<String> STANDARD_CATEGORIES = Set.of(
            "GROCERIES", "DINING", "TRANSPORTATION", "SHOPPING", "UTILITIES",
            "ENTERTAINMENT", "HEALTHCARE", "TRAVEL", "HOUSING", "SALARY",
            "TRANSFER", "FEES", "OTHER");

    private AiPromptPrivacyFilter() {}

    static String redactText(String text) {
        if (text == null) return "";
        String redacted = JSON_SECRET.matcher(text).replaceAll("$1" + REDACTED + "\"");
        redacted = JWT.matcher(redacted).replaceAll(REDACTED);
        redacted = JWT_COMPACT.matcher(redacted).replaceAll(REDACTED);
        redacted = LABELED_SECRET.matcher(redacted).replaceAll(REDACTED);
        redacted = EMAIL.matcher(redacted).replaceAll(REDACTED);
        redacted = UUID.matcher(redacted).replaceAll(REDACTED);
        redacted = IBAN.matcher(redacted).replaceAll(REDACTED);
        redacted = PHONE.matcher(redacted).replaceAll(REDACTED);
        return LONG_NUMBER.matcher(redacted).replaceAll(REDACTED);
    }

    static String redactConversationMessage(String text) {
        String filtered = redactText(text);
        return filtered.length() > MAX_HISTORY_MESSAGE ? filtered.substring(0, MAX_HISTORY_MESSAGE) : filtered;
    }

    /**
     * Explicit allowlist only; identifiers, bank names, descriptions, merchant
     * strings, access tokens and unknown future response fields never pass.
     */
    static String minimizeFinancialContext(String rawContext) {
        if (rawContext == null || rawContext.isBlank()) return "{}";
        try {
            JsonNode source = JSON.readTree(rawContext);
            if (source == null || !source.isObject()) return "{}";
            Map<String, Object> out = new LinkedHashMap<>();
            copyInteger(source, out, "periodDays");
            copyInteger(source, out, "transactionCount");
            copyBoolean(source, out, "truncated");
            copyText(source, out, "generatedAt");
            copyText(source, out, "periodStart");

            List<Map<String, Object>> accounts = new ArrayList<>();
            if (source.path("accounts").isArray()) {
                for (JsonNode account : source.path("accounts")) {
                    Map<String, Object> minimal = new LinkedHashMap<>();
                    copyCurrency(account, minimal);
                    copyDecimal(account, minimal, "balance");
                    copyText(account, minimal, "status");
                    accounts.add(minimal);
                }
            }
            out.put("accounts", accounts);

            List<Map<String, Object>> transactions = new ArrayList<>();
            if (source.path("transactions").isArray()) {
                for (JsonNode transaction : source.path("transactions")) {
                    Map<String, Object> minimal = new LinkedHashMap<>();
                    copyCurrency(transaction, minimal);
                    copyDecimal(transaction, minimal, "amount");
                    copyCategory(transaction, minimal);
                    copyText(transaction, minimal, "direction");
                    copyText(transaction, minimal, "status");
                    // Coarsen timestamp to day and never disclose exact purchase time.
                    String when = transaction.path("transactionDate").asText("");
                    if (when.length() >= 10 && when.substring(0, 10).matches("\\d{4}-\\d{2}-\\d{2}")) {
                        minimal.put("transactionDate", when.substring(0, 10));
                    }
                    transactions.add(minimal);
                }
            }
            out.put("transactions", transactions);
            return JSON.writeValueAsString(out);
        } catch (Exception exception) {
            // Malformed source data must never fall back to forwarding raw JSON.
            return "{}";
        }
    }

    private static void copyText(JsonNode from, Map<String, Object> to, String key) {
        JsonNode value = from.path(key);
        if (value.isTextual()) {
            // User-controlled strings can hide PII even in category/status fields.
            to.put(key, redactText(value.asText()));
        }
    }

    private static void copyCategory(JsonNode transaction, Map<String, Object> to) {
        String value = transaction.path("category").asText("").trim()
                .toUpperCase(java.util.Locale.ROOT);
        // Custom category labels may contain people, locations or other private text.
        to.put("category", STANDARD_CATEGORIES.contains(value) ? value : "OTHER");
    }

    private static void copyCurrency(JsonNode from, Map<String, Object> to) {
        String value = from.path("currency").asText("").trim().toUpperCase(java.util.Locale.ROOT);
        if (value.matches("[A-Z]{3}")) to.put("currency", value);
    }

    private static void copyDecimal(JsonNode from, Map<String, Object> to, String key) {
        JsonNode value = from.path(key);
        if (value.isNumber()) to.put(key, value.decimalValue());
    }

    private static void copyInteger(JsonNode from, Map<String, Object> to, String key) {
        JsonNode value = from.path(key);
        if (value.isIntegralNumber()) to.put(key, value.intValue());
    }

    private static void copyBoolean(JsonNode from, Map<String, Object> to, String key) {
        JsonNode value = from.path(key);
        if (value.isBoolean()) to.put(key, value.booleanValue());
    }
}
