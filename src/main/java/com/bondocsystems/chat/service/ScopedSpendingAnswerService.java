package com.bondocsystems.chat.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Strict-mode spending totals are calculated only from authenticated, complete
 * transaction evidence. Unsupported scope is refused, never inferred by a model.
 */
final class ScopedSpendingAnswerService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern SPENDING_INTENT = Pattern.compile(
            "(?i)\\b(spend|spent|spending|expenses?|purchases?|cost|costs|paid|outgoings?)\\b");
    private static final Pattern AMOUNT_INTENT = Pattern.compile(
            "(?i)\\b(how much|total|sum|amount|overall|biggest|highest|most|breakdown|average)\\b");
    private static final Pattern WHAT_SPENDING = Pattern.compile(
            "(?i)\\bwhat\\s+(?:was|were|is|are)\\s+(?:my|our|the)\\s+"
            + "(?:total\\s+)?(?:spending|expenses?|costs?)\\b");
    private static final Pattern LAST_DAYS = Pattern.compile(
            "(?i)\\blast\\s+(\\d{1,3})\\s+days?\\b");
    private static final Pattern EXPLICIT_RANGE = Pattern.compile(
            "(?i)\\b(this month|last month|last\\s+\\d{1,3}\\s+days?)\\b");
    private static final Pattern DATE_SCOPE = Pattern.compile(
            "(?i)\\b(this month|last month|today|yesterday|this week|last week|"
            + "last\\s+\\d+\\s+(?:days?|weeks?|months?|years?)|in\\s+\\d{4}|"
            + "from\\s+\\S+\\s+to\\s+\\S+)\\b");
    private static final Pattern CATEGORY_HINT = Pattern.compile(
            "(?i)\\b(food|grocer(?:y|ies)|supermarket|dining|restaurants?|"
            + "transport(?:ation)?|shopping|utilities|entertainment|healthcare|"
            + "travel|housing|fees|salary|transfer|rent|fuel|coffee|"
            + "clothing|electronics|medical|subscription)\\b");
    private static final String UNSUPPORTED =
            "I can't verify a spending total for that requested category and date range. "
            + "Please ask for all spending or for food, groceries, dining, transportation, "
            + "shopping, utilities, entertainment, healthcare, travel, housing or fees, "
            + "using this month, last month or the last N days.";
    private static final String INCOMPLETE =
            "I can't calculate a reliable spending total from the available Transaction Service "
            + "records because the requested period is not fully covered or the data is incomplete.";

    private ScopedSpendingAnswerService() {}

    /** null means this is not a quantitative spending-total request. */
    static String answer(String question, String context) {
        if (question == null || !SPENDING_INTENT.matcher(question).find()
                || !(AMOUNT_INTENT.matcher(question).find()
                        || WHAT_SPENDING.matcher(question).find())) return null;
        // Merchant questions use their own authenticated ranking handler.
        if (question.toLowerCase(Locale.ROOT).matches(
                ".*\\b(merchant|merchants|store|stores|retailer|retailers)\\b.*")) return null;

        String q = question.toLowerCase(Locale.ROOT);
        // Rankings, breakdowns and averages require different deterministic algorithms.
        if (contains(q, "biggest", "highest", "most", "breakdown", "average",
                "top", "largest", "by\\s+category", "per\\s+category")
                || (contains(q, "on") && !CATEGORY_HINT.matcher(q).find())) return UNSUPPORTED;
        boolean food = contains(q, "food");
        boolean groceries = food || contains(q, "grocer(?:y|ies)", "supermarket");
        boolean dining = food || contains(q, "dining", "restaurants?");
        Set<String> categories = new java.util.HashSet<>();
        if (groceries) categories.add("GROCERIES");
        if (dining) categories.add("DINING");
        addCategory(q, categories, "transport(?:ation)?", "TRANSPORTATION");
        addCategory(q, categories, "shopping", "SHOPPING");
        addCategory(q, categories, "utilities", "UTILITIES");
        addCategory(q, categories, "entertainment", "ENTERTAINMENT");
        addCategory(q, categories, "healthcare", "HEALTHCARE");
        addCategory(q, categories, "travel", "TRAVEL");
        addCategory(q, categories, "housing", "HOUSING");
        addCategory(q, categories, "fees", "FEES");

        // Never silently drop an unrecognized requested category.
        Matcher hints = CATEGORY_HINT.matcher(q);
        while (hints.find()) {
            String term = hints.group().toLowerCase(Locale.ROOT);
            if (term.matches("rent|fuel|coffee|clothing|electronics|medical|subscription")
                    || term.equals("salary") || term.equals("transfer")) {
                return UNSUPPORTED;
            }
        }

        boolean allSpending = categories.isEmpty()
                && !CATEGORY_HINT.matcher(q).find();
        // Date filters we cannot interpret must not fall through to an unrestricted total.
        Matcher requestedRange = EXPLICIT_RANGE.matcher(q);
        if (!requestedRange.find() || hasOtherDateConstraint(q)) return UNSUPPORTED;

        if (context == null) return INCOMPLETE;
        JsonNode root;
        try { root = JSON.readTree(context); }
        catch (Exception exception) { return INCOMPLETE; }
        if (root == null || !root.isObject() || !root.path("transactions").isArray()
                || !root.path("periodDays").isIntegralNumber()
                || root.path("periodDays").asInt() < 1
                || root.path("truncated").asBoolean(true)) return INCOMPLETE;

        OffsetDateTime asOf;
        try { asOf = OffsetDateTime.parse(root.path("generatedAt").asText()); }
        catch (DateTimeParseException exception) { return INCOMPLETE; }

        OffsetDateTime start;
        OffsetDateTime end = asOf;
        String label;
        String range = requestedRange.group(1).toLowerCase(Locale.ROOT);
        if (range.equals("this month")) {
            start = asOf.withDayOfMonth(1).toLocalDate().atStartOfDay().atOffset(asOf.getOffset());
            label = asOf.getMonth() + " " + asOf.getYear() + " (month to date)";
        } else if (range.equals("last month")) {
            OffsetDateTime firstThisMonth = asOf.withDayOfMonth(1)
                    .toLocalDate().atStartOfDay().atOffset(asOf.getOffset());
            end = firstThisMonth;
            start = firstThisMonth.minusMonths(1);
            label = start.getMonth() + " " + start.getYear();
        } else {
            Matcher days = LAST_DAYS.matcher(range);
            if (!days.find()) return UNSUPPORTED;
            int dayCount = Integer.parseInt(days.group(1));
            if (dayCount < 1) return UNSUPPORTED;
            start = asOf.minusDays(dayCount);
            label = "last " + dayCount + " days";
        }

        OffsetDateTime coverageStart = asOf.minusDays(root.path("periodDays").asInt());
        if (root.path("periodStart").isTextual()) {
            try {
                OffsetDateTime reportedStart = OffsetDateTime.parse(root.path("periodStart").asText());
                if (reportedStart.isAfter(coverageStart)) coverageStart = reportedStart;
            } catch (DateTimeParseException exception) {
                return INCOMPLETE;
            }
        }
        if (start.isBefore(coverageStart) || !start.isBefore(end)) return INCOMPLETE;

        Map<String, BigDecimal> totals = new TreeMap<>();
        int count = 0;
        for (JsonNode tx : root.path("transactions")) {
            if (!"COMPLETED".equalsIgnoreCase(tx.path("status").asText())
                    || !"DEBIT".equalsIgnoreCase(tx.path("direction").asText())) continue;
            String category = tx.path("category").asText("").toUpperCase(Locale.ROOT);
            if (!allSpending && !categories.contains(category)) continue;
            OffsetDateTime date;
            try { date = OffsetDateTime.parse(tx.path("transactionDate").asText()); }
            catch (DateTimeParseException exception) { return INCOMPLETE; }
            if (date.isBefore(start) || date.isAfter(end)
                    || (range.equals("last month") && date.isEqual(end))) continue;
            JsonNode amount = tx.path("amount");
            String currency = tx.path("currency").asText("").toUpperCase(Locale.ROOT).trim();
            if (!amount.isNumber() || amount.decimalValue().signum() < 0
                    || !currency.matches("[A-Z]{3}")) return INCOMPLETE;
            totals.merge(currency, amount.decimalValue(), BigDecimal::add);
            count++;
        }

        String scope = allSpending ? "all categories" : String.join(" + ", new java.util.TreeSet<>(categories));
        if (totals.isEmpty()) {
            return "No completed debit transactions for " + scope + " were found for " + label
                    + " (" + start.toLocalDate() + " to " + end.toLocalDate() + "). "
                    + "Source: Transaction Service. Pending transactions and credits excluded.";
        }
        StringBuilder answer = new StringBuilder("Completed spending for ")
                .append(scope).append(" during ").append(label).append(" (")
                .append(start.toLocalDate()).append(" to ").append(end.toLocalDate()).append("): ");
        for (var entry : totals.entrySet()) {
            if (answer.charAt(answer.length() - 1) != ' ') answer.append("; ");
            answer.append(entry.getKey()).append(" ")
                    .append(entry.getValue().setScale(2, RoundingMode.HALF_UP).toPlainString());
        }
        return answer.append(" across ").append(count)
                .append(" transaction(s). Source: Transaction Service, as of ").append(asOf)
                .append(". Pending transactions and credits excluded; currencies were not combined.")
                .toString();
    }

    private static boolean contains(String q, String... expressions) {
        for (String expression : expressions) {
            if (Pattern.compile("\\b(?:" + expression + ")\\b").matcher(q).find()) return true;
        }
        return false;
    }

    private static void addCategory(String q, Set<String> categories, String expression, String value) {
        if (contains(q, expression)) categories.add(value);
    }

    private static boolean hasOtherDateConstraint(String question) {
        Matcher date = DATE_SCOPE.matcher(question);
        int count = 0;
        while (date.find()) count++;
        return count != 1;
    }
}
