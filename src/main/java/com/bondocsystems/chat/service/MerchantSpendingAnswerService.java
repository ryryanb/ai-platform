package com.bondocsystems.chat.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Ranks merchants using authenticated Transaction Service records.
 * The model never calculates or invents merchant names or spending totals.
 */
final class MerchantSpendingAnswerService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern MERCHANT_QUESTION = Pattern.compile(
            "(?is)(?=.*\\b(?:merchant|merchants|store|stores|shop|shops|retailer|retailers)\\b)"
            + "(?=.*\\b(?:spend|spent|spending|most|top|highest|biggest)\\b).*");
    private static final Pattern LAST_DAYS = Pattern.compile("(?i)\\blast\\s+(\\d{1,3})\\s+days?\\b");
    private static final String UNAVAILABLE = "I can't reliably rank merchants because the available "
            + "Transaction Service data is incomplete, invalid, or does not cover the requested period.";

    private MerchantSpendingAnswerService() {}

    /** Returns null when this question does not ask for merchant spending. */
    static String answer(String question, String financialContext) {
        if (question == null || !MERCHANT_QUESTION.matcher(question).matches()) return null;
        if (financialContext == null) return UNAVAILABLE;

        JsonNode root;
        try {
            root = JSON.readTree(financialContext);
        } catch (Exception exception) {
            return UNAVAILABLE;
        }
        if (root == null || !root.isObject()) return UNAVAILABLE;
        JsonNode transactions = root.path("transactions");
        int coverageDays = root.path("periodDays").asInt(-1);
        if (!transactions.isArray() || coverageDays < 1 || root.path("truncated").asBoolean(true)) {
            return UNAVAILABLE;
        }

        Matcher window = LAST_DAYS.matcher(question);
        int requestedDays = coverageDays;
        if (window.find()) {
            requestedDays = Integer.parseInt(window.group(1));
        }
        if (requestedDays < 1 || requestedDays > coverageDays) return UNAVAILABLE;

        OffsetDateTime asOf;
        try {
            asOf = OffsetDateTime.parse(root.path("generatedAt").asText());
        } catch (DateTimeParseException exception) {
            return UNAVAILABLE;
        }
        OffsetDateTime from = asOf.minusDays(requestedDays);

        // Currency is part of the key: never rank USD and PHP together.
        Map<String, Map<String, MerchantTotal>> byCurrency = new TreeMap<>();
        int missingMerchantCount = 0;
        for (JsonNode transaction : transactions) {
            if (!"COMPLETED".equalsIgnoreCase(transaction.path("status").asText())
                    || !"DEBIT".equalsIgnoreCase(transaction.path("direction").asText())) {
                continue;
            }
            OffsetDateTime date;
            try {
                date = OffsetDateTime.parse(transaction.path("transactionDate").asText());
            } catch (DateTimeParseException exception) {
                return UNAVAILABLE;
            }
            if (date.isBefore(from) || date.isAfter(asOf)) continue;
            JsonNode amountNode = transaction.path("amount");
            String currency = transaction.path("currency").asText("").trim().toUpperCase(Locale.ROOT);
            if (!amountNode.isNumber() || amountNode.decimalValue().signum() < 0
                    || !currency.matches("[A-Z]{3}")) return UNAVAILABLE;

            String merchant = transaction.path("merchant").asText("").trim().replaceAll("\\s+", " ");
            if (merchant.isEmpty()) {
                missingMerchantCount++;
                continue;
            }
            String normalized = merchant.toLowerCase(Locale.ROOT);
            MerchantTotal total = byCurrency.computeIfAbsent(currency, ignored -> new HashMap<>())
                    .computeIfAbsent(normalized, ignored -> new MerchantTotal(merchant));
            total.amount = total.amount.add(amountNode.decimalValue());
            total.transactions++;
        }

        if (byCurrency.isEmpty()) {
            return "I found no completed debit transactions with a named merchant in the last "
                    + requestedDays + " days of available Transaction Service data (as of " + asOf
                    + ")." + (missingMerchantCount > 0
                    ? " " + missingMerchantCount + " completed debit(s) had no merchant name." : "");
        }

        StringBuilder answer = new StringBuilder("**Top merchants by completed debit spending**")
                .append(" (last ").append(requestedDays).append(" days; as of ").append(asOf).append("):");
        for (var currency : byCurrency.entrySet()) {
            answer.append("\\n\\n**").append(currency.getKey()).append("**");
            List<MerchantTotal> rankings = new ArrayList<>(currency.getValue().values());
            rankings.sort(Comparator.comparing((MerchantTotal item) -> item.amount).reversed()
                    .thenComparing(item -> item.displayName.toLowerCase(Locale.ROOT)));
            for (int index = 0; index < Math.min(5, rankings.size()); index++) {
                MerchantTotal item = rankings.get(index);
                answer.append("\\n").append(index + 1).append(". ")
                        .append(item.displayName).append(" — ").append(currency.getKey()).append(" ")
                        .append(item.amount.setScale(2, RoundingMode.HALF_UP).toPlainString())
                        .append(" (").append(item.transactions).append(" transaction(s))");
            }
        }
        answer.append("\\n\\nSource: Transaction Service. Pending transactions and credits excluded; currencies ranked separately.");
        if (missingMerchantCount > 0) {
            answer.append(" ").append(missingMerchantCount)
                    .append(" completed debit transaction(s) with missing merchant names were excluded.");
        }
        return answer.toString();
    }

    private static final class MerchantTotal {
        private final String displayName;
        private BigDecimal amount = BigDecimal.ZERO;
        private int transactions;

        private MerchantTotal(String displayName) {
            this.displayName = displayName;
        }
    }
}
