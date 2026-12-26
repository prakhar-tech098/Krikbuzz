package com.krikbuzz.backend.ai;

import com.krikbuzz.backend.chat.ChatMessage;
import com.krikbuzz.backend.chat.ChatRepository;
import com.krikbuzz.backend.chat.ChatService;
import com.krikbuzz.backend.chat.KeywordModerationService;
import com.krikbuzz.backend.chat.ModerationService;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.entity.User;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.repository.UserRepository;
import com.krikbuzz.backend.service.MatchService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatModerationAiTest {

    @Mock GeminiClient gemini;
    @Mock ChatRepository chatRepository;
    @Mock UserRepository userRepository;
    @Mock MatchService matchService;
    @Mock ModerationService moderation;
    @Mock ApplicationEventPublisher publisher;
    @Mock PlatformTransactionManager transactionManager;

    private AiModerationService aiModeration() {
        return new AiModerationService(new KeywordModerationService(true, List.of("idiot", "moron")), gemini, true);
    }

    // ---------------- moderation: Gemini + deterministic fallback ----------------

    @Test
    void obviousAbuseIsBlockedByTheKeywordFilterWithoutCallingGemini() {
        ModerationService.Verdict verdict = aiModeration().check("you are an idiot");

        assertThat(verdict.allowed()).isFalse();
        verify(gemini, never()).generate(anyString(), anyString(), anyInt(), anyDouble());
    }

    @Test
    void geminiBlockAndSafetyBlockRejectTheMessage() {
        when(gemini.isConfigured()).thenReturn(true);
        when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble()))
                .thenReturn(Optional.of(new GeminiClient.Response("BLOCK", false)))
                .thenReturn(Optional.of(new GeminiClient.Response("", true)));

        assertThat(aiModeration().check("subtle personal attack").allowed()).isFalse();
        assertThat(aiModeration().check("another one").allowed()).isFalse();
    }

    @Test
    void geminiAllowKeepsAnOrdinaryMessage() {
        when(gemini.isConfigured()).thenReturn(true);
        when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble()))
                .thenReturn(Optional.of(new GeminiClient.Response("ALLOW", false)));

        assertThat(aiModeration().check("what a six!").allowed()).isTrue();
    }

    @Test
    void whenGeminiFailsOrTimesOutTheKeywordResultIsUsed() {
        when(gemini.isConfigured()).thenReturn(true);
        when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble())).thenReturn(Optional.empty());

        assertThat(aiModeration().check("great over").allowed()).isTrue();
        assertThat(aiModeration().check("what a moron").allowed()).isFalse();
    }

    @Test
    void withoutAGeminiKeyOnlyTheKeywordFilterRuns() {
        when(gemini.isConfigured()).thenReturn(false);

        assertThat(aiModeration().check("lovely batting").allowed()).isTrue();
        verify(gemini, never()).generate(anyString(), anyString(), anyInt(), anyDouble());
    }

    // ---------------- the chat rate limit protects the AI from floods ----------------

    @Test
    void theRateLimitStopsFloodsBeforeAnyAiModerationCall() {
        ChatService service = new ChatService(chatRepository, userRepository, matchService, moderation, publisher,
                transactionManager, 5, 10);
        Match match = Match.builder().id("demo").teamA("India").teamB("Australia").status("LIVE").build();
        match.setActiveCycleId("cycle-1");
        User fan = User.builder().id(1L).name("Fan").email("fan@example.com").role(User.Role.FAN).build();
        lenient().when(matchService.getMatchById("demo")).thenReturn(match);
        lenient().when(userRepository.findByEmail("fan@example.com")).thenReturn(Optional.of(fan));
        lenient().when(moderation.check(anyString())).thenReturn(ModerationService.Verdict.allow());
        lenient().when(chatRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        for (int i = 0; i < 5; i++) {
            service.send("demo", "fan@example.com", "message " + i);
        }
        assertThatThrownBy(() -> service.send("demo", "fan@example.com", "message 6"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getRetryAfterSeconds()).isBetween(1, 10);
                });

        verify(moderation, times(5)).check(anyString());     // the 6th message never reached the AI
    }
}