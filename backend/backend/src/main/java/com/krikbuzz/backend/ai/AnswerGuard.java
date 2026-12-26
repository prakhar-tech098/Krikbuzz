package com.krikbuzz.backend.ai;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rejects an AI answer that mentions a number, an "A. Surname" player, or a capitalised word that is absent
 * from the verified facts. Rejected answers are replaced by the deterministic database answer.
 * Limitation: a hallucination made only of words that all appear in the facts cannot be detected.
 */
public final class AnswerGuard {

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern INITIAL_NAME = Pattern.compile("\\b[A-Z]\\. [A-Z][a-zA-Z'-]+");
    private static final Pattern CAPITAL_WORD = Pattern.compile("[A-Z][a-zA-Z'-]{2,}");

    private AnswerGuard() {
    }

    public static boolean isGrounded(String answer, String factsJson) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        Set<String> factNumbers = new HashSet<>();
        Matcher facts = NUMBER.matcher(factsJson);
        while (facts.find()) {
            factNumbers.add(facts.group());
        }
        Matcher numbers = NUMBER.matcher(answer);
        while (numbers.find()) {
            if (!factNumbers.contains(numbers.group())) {
                return false;
            }
        }

        Matcher names = INITIAL_NAME.matcher(answer);
        while (names.find()) {
            if (!factsJson.contains(names.group())) {
                return false;
            }
        }

        String lowerFacts = factsJson.toLowerCase(Locale.ROOT);
        Matcher words = CAPITAL_WORD.matcher(answer);
        while (words.find()) {
            if (!startsSentence(answer, words.start())
                    && !lowerFacts.contains(words.group().toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsSentence(String text, int index) {
        for (int i = index - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c)) {
                return c == '.' || c == '!' || c == '?' || c == ':';
            }
        }
        return true;
    }
}