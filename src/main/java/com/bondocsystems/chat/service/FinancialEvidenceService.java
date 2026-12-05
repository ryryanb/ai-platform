package com.bondocsystems.chat.service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Fail-closed checks for financial answers. Facts come from the authenticated
 * Account and Transaction Services, never from prior AI messages.
 *
 * This is a safety boundary for monetary figures, not a claim that arbitrary
 * model prose has been formally verified.
 */
final class FinancialEvidenceService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern FINANCIAL_QUESTION = Pattern.compile(
            "(?i)\\b(spend|spent|spending|expense|income|transaction|balance|account|"
            + "deposit|withdraw|payment|merchant|grocer(?:y|ies)?|budget|saving|salary|cash|"
            + "afford|purchase|financial|money|debit|credit|amount|total|bill|bills|funds|transfer|peso|dollar|php|usd)\\b");
    private static final Pattern MONEY = Pattern.compile(
            "(?i)(₱|\\$|\\bPHP\\s*|\\bUSD\\s*|\\bEUR\\s*|\\bGBP\\s*|\\bSGD\\s*|\\bAUD\\s*|\\bCAD\\s*)"
            + "([+-]?[0-9][0-9,]*(?:\\.[0-9]{1,4})?)"
            + "|([+-]?[0-9][0-9,]*(?:\\.[0-9]{1,4})?)\\s*(PHP|USD|EUR|GBP|SGD|AUD|CAD)\\b");

    private static final String NO_DATA = "I couldn't find any account or transaction records in the available financial data. "
            + "I can't give a reliable financial figure without supporting records.";
    private static final String UNSUPPORTED = "I couldn't verify the monetary amounts in that answer against your "
            + "available account and transaction records, so I won't present them as facts. "
            + "Try asking about a specific account, category, or the available transaction period.";

    private FinancialEvidenceService() {}

    static boolean isFinancialQuestion(String question) {
        return question != null && FINANCIAL_QUESTION.matcher(question).find();
    }

    /** Return an answer only when no eligible evidence exists for a financial question. */
    static String missingDataAnswer(String question, String financialContext) {
        if (!isFinancialQuestion(question) || financialContext == null) return null;
        JsonNode root = parse(financialContext);
        if (root == null) return NO_DATA;
        JsonNode accounts = root.path("accounts");
        JsonNode transactions = root.path("transactions");
        if (!accounts.isArray() || !transactions.isArray()) return NO_DATA;
        if (accounts.isEmpty() && transactions.isEmpty()) return NO_DATA;
        String request = question.toLowerCase(Locale.ROOT);
        boolean balanceQuestion = request.matches(".*\\b(balance|balances|available funds)\\b.*");
        boolean transactionQuestion = request.matches(
                ".*\\b(spend|spent|spending|expense|expenses|transaction|transactions|merchant|groceries|income|salary|deposit|purchase)\\b.*");
        if (balanceQuestion && accounts.isEmpty()) {
            return "I don't have account records to verify your balance. I won't estimate it from transactions.";
        }
        if (transactionQuestion && transactions.isEmpty()) {
            return "There are no transactions in the available period, so I can't verify a spending or income amount.";
        }
        return null;
    }

    /** Verify explicit currency amounts against evidence and deterministic sums. */
    static String verifiedAnswer(String answer, String financialContext) {
        if (financialContext == null || answer == null || answer.isBlank()) return answer;
        JsonNode root = parse(financialContext);
        if (root == null) return UNSUPPORTED;

        Map<String, Set<BigDecimal>> figures = new HashMap<>();
        Map<String, BigDecimal> totals = new HashMap<>();
        JsonNode accounts = root.path("accounts");
        JsonNode transactions = root.path("transactions");
        if (!accounts.isArray() || !transactions.isArray()) return UNSUPPORTED;

        for (JsonNode account : accounts) {
            addFigure(figures, account.path("currency").asText(), account.path("balance"));
        }
        for (JsonNode transaction : transactions) {
            String currency = currency(transaction.path("currency").asText());
            JsonNode amount = transaction.path("amount");
            addFigure(figures, currency, amount);
            if (!transaction.path("status").asText().equalsIgnoreCase("COMPLETED")
                    || currency.isEmpty() || !amount.isNumber()) continue;
            BigDecimal value = amount.decimalValue();
            String direction = transaction.path("direction").asText().toUpperCase(Locale.ROOT);
            if (!direction.equals("DEBIT") && !direction.equals("CREDIT")) continue;
            totals.merge(currency + ":" + direction, value, BigDecimal::add);
            String category = transaction.path("category").asText().toUpperCase(Locale.ROOT);
            totals.merge(currency + ":" + direction + ":" + category, value, BigDecimal::add);
        }
        for (Map.Entry<String, BigDecimal> entry : totals.entrySet()) {
            addFigure(figures, entry.getKey().split(":")[0], entry.getValue());
        }

        Matcher matcher = MONEY.matcher(answer);
        while (matcher.find()) {
            String token = matcher.group(1) != null ? matcher.group(1).trim() : matcher.group(4);
            String number = matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
            String curr = currency(token);
            try {
                BigDecimal value = new BigDecimal(number.replace(",", ""));
                if (figures.getOrDefault(curr, Set.of()).stream().noneMatch(verified -> verified.compareTo(value) == 0)) {
                    return UNSUPPORTED;
                }
            } catch (NumberFormatException ex) {
                return UNSUPPORTED;
            }
        }
        return answer;
    }

    private static JsonNode parse(String json) {
        try {
            JsonNode root = JSON.readTree(json);
            return root != null && root.isObject() ? root : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void addFigure(Map<String, Set<BigDecimal>> figures, String currency, JsonNode amount) {
        if (amount == null || !amount.isNumber()) return;
        addFigure(figures, currency, amount.decimalValue());
    }

    private static void addFigure(Map<String, Set<BigDecimal>> figures, String rawCurrency, BigDecimal value) {
        String curr = currency(rawCurrency);
        if (!curr.isEmpty()) figures.computeIfAbsent(curr, ignored -> new HashSet<>()).add(value);
    }

    private static String currency(String raw) {
        if (raw == null) return "";
        String value = raw.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "₱", "PHP" -> "PHP";
            case "$", "USD" -> "USD";
            case "EUR", "GBP", "SGD", "AUD", "CAD" -> value;
            default -> "";
        };
    }
}
