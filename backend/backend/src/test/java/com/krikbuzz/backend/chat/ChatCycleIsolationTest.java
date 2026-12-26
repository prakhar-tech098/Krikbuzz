package com.krikbuzz.backend.chat;

import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.entity.User;
import com.krikbuzz.backend.repository.UserRepository;
import com.krikbuzz.backend.service.MatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatCycleIsolationTest {

    @Mock ChatRepository chatRepository;
    @Mock UserRepository userRepository;
    @Mock MatchService matchService;
    @Mock ModerationService moderationService;
    @Mock ApplicationEventPublisher publisher;
    @Mock PlatformTransactionManager transactionManager;

    private ChatService service;
    private Match match;
    private User fan;

    @BeforeEach
    void setUp() {
        service = new ChatService(chatRepository, userRepository, matchService, moderationService, publisher,
                transactionManager, 5, 10);
        match = Match.builder().id("demo").teamA("India").teamB("Australia").status("LIVE").build();
        fan = User.builder().id(1L).name("Fan").email("fan@example.com").role(User.Role.FAN).build();

        lenient().when(matchService.getMatchById("demo")).thenAnswer(inv -> match);
        lenient().when(userRepository.findByEmail("fan@example.com")).thenReturn(Optional.of(fan));
        lenient().when(moderationService.check(anyString())).thenReturn(ModerationService.Verdict.allow());
        lenient().when(chatRepository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private ChatMessage message(String cycleId, String text) {
        return ChatMessage.builder().id(1L).user(fan).matchId("demo").matchCycleId(cycleId).text(text)
                .createdAt(LocalDateTime.now()).build();
    }

    @Test
    void historyOnlyContainsTheActiveCycle() {
        match.setActiveCycleId("cycle-2");
        when(chatRepository.findRecent(eq("cycle-2"), any(Pageable.class)))
                .thenReturn(List.of(message("cycle-2", "new match chat")));

        List<ChatMessageResponse> history = service.getRecent("demo", 50);

        assertThat(history).extracting(ChatMessageResponse::text).containsExactly("new match chat");
        assertThat(history).extracting(ChatMessageResponse::matchCycleId).containsOnly("cycle-2");
        verify(chatRepository, never()).findRecent(eq("cycle-1"), any(Pageable.class));
    }

    @Test
    void aFreshCycleHasAnEmptyChatWhileOldMessagesStayStored() {
        match.setActiveCycleId("cycle-2");
        when(chatRepository.findRecent(eq("cycle-2"), any(Pageable.class))).thenReturn(List.of());

        assertThat(service.getRecent("demo", 50)).isEmpty();
        verify(chatRepository, never()).deleteAll();
        verify(chatRepository, never()).deleteById(any());
    }

    @Test
    void newMessagesAreStampedWithTheActiveCycle() {
        match.setActiveCycleId("cycle-1");
        service.send("demo", "fan@example.com", "first match");

        match.setActiveCycleId("cycle-2");
        ChatMessageResponse second = service.send("demo", "fan@example.com", "second match");

        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatRepository, org.mockito.Mockito.times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(ChatMessage::getMatchCycleId)
                .containsExactly("cycle-1", "cycle-2");
        assertThat(second.matchCycleId()).isEqualTo("cycle-2");
    }
}