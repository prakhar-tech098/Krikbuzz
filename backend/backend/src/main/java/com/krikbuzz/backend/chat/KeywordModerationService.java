package com.krikbuzz.backend.chat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class KeywordModerationService implements ModerationService {

    private final boolean enabled;
    private final Set<String> blockedWords;

    public KeywordModerationService(
            @Value("${chat.moderation.enabled:true}") boolean enabled,
            @Value("${chat.moderation.blocked-words:idiot,moron,stupid,scum,bastard,bitch,fuck,shit,asshole}")
            List<String> blockedWords) {
        this.enabled = enabled;
        this.blockedWords = blockedWords.stream()
                .map(word -> word.trim().toLowerCase(Locale.ROOT))
                .filter(word -> !word.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Verdict check(String text) {
        if (!enabled || blockedWords.isEmpty()) {
            return Verdict.allow();
        }
        for (String token : normalize(text).split("[^a-z]+")) {
            if (blockedWords.contains(token)) {
                return Verdict.reject("Message rejected: it violates the chat guidelines");
            }
        }
        return Verdict.allow();
    }

    private String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (char c : text.toLowerCase(Locale.ROOT).toCharArray()) {
            sb.append(switch (c) {
                case '0' -> 'o';
                case '1' -> 'i';
                case '3' -> 'e';
                case '4', '@' -> 'a';
                case '5', '$' -> 's';
                case '7' -> 't';
                default -> c;
            });
        }
        return sb.toString();
    }
}