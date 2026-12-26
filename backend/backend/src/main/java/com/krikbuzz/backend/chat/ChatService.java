package com.krikbuzz.backend.chat;

import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.entity.User;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.match.MatchCycleResolver;
import com.krikbuzz.backend.repository.UserRepository;
import com.krikbuzz.backend.service.MatchService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Service
public class ChatService {

    /** Published inside the save transaction; broadcast happens only after it commits. */
    public record ChatMessageSavedEvent(String matchId, ChatMessageResponse message) {
    }

    private static final int MAX_HISTORY = 100;

    private final ChatRepository chatRepository;
    private final UserRepository userRepository;
    private final MatchService matchService;
    private final ModerationService moderationService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final int maxMessages;
    private final long windowNanos;
    private final int windowSeconds;

    // Sliding window of message timestamps (System.nanoTime) per user id
    private final ConcurrentHashMap<Long, Deque<Long>> windows = new ConcurrentHashMap<>();

    public ChatService(ChatRepository chatRepository,
                       UserRepository userRepository,
                       MatchService matchService,
                       ModerationService moderationService,
                       ApplicationEventPublisher eventPublisher,
                       PlatformTransactionManager transactionManager,
                       @Value("${chat.rate-limit.max-messages:5}") int maxMessages,
                       @Value("${chat.rate-limit.window-seconds:10}") int windowSeconds) {
        this.chatRepository = chatRepository;
        this.userRepository = userRepository;
        this.matchService = matchService;
        this.moderationService = moderationService;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.maxMessages = maxMessages;
        this.windowSeconds = windowSeconds;
        this.windowNanos = TimeUnit.SECONDS.toNanos(windowSeconds);
    }

    /** Not transactional on purpose: the (possibly remote) moderation call must not hold a DB connection. */
    public ChatMessageResponse send(String matchId, String email, String rawText) {
        Match match = matchService.getMatchById(matchId);
        String cycleId = match.getActiveCycleId(); // the message belongs to the match being played right now

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Authenticated user no longer exists"));

        String text = rawText == null ? "" : rawText.trim();
        if (text.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Message text is required");
        }

        long retryAfterMillis = acquire(user.getId());
        if (retryAfterMillis > 0) {
            int retryAfterSeconds = (int) Math.max(1, TimeUnit.MILLISECONDS.toSeconds(retryAfterMillis + 999));
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Rate limit exceeded: at most " + maxMessages + " messages per " + windowSeconds + " seconds",
                    retryAfterSeconds);
        }

        ModerationService.Verdict verdict = moderationService.check(text);
        if (!verdict.allowed()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, verdict.reason());
        }

        return transactionTemplate.execute(status -> {
            ChatMessage saved = chatRepository.save(ChatMessage.builder()
                    .user(user)
                    .matchId(matchId)
                    .matchCycleId(cycleId)
                    .text(text)
                    .build());

            ChatMessageResponse response = ChatMessageResponse.from(saved);
            eventPublisher.publishEvent(new ChatMessageSavedEvent(matchId, response));
            return response;
        });
    }

    /** Recent messages of the ACTIVE match cycle only (older cycles stay stored as history). */
    @Transactional(readOnly = true)
    public List<ChatMessageResponse> getRecent(String matchId, int limit) {
        Match match = matchService.getMatchById(matchId);
        String cycleId = match.getActiveCycleId() == null ? MatchCycleResolver.NO_CYCLE : match.getActiveCycleId();

        int size = Math.min(Math.max(limit, 1), MAX_HISTORY);
        List<ChatMessage> newestFirst = new ArrayList<>(chatRepository.findRecent(cycleId, PageRequest.of(0, size)));
        Collections.reverse(newestFirst);
        return newestFirst.stream().map(ChatMessageResponse::from).toList();
    }

    /** Atomic per-user sliding window. Returns 0 if a slot was taken, else milliseconds until one frees up. */
    private long acquire(long userId) {
        Deque<Long> timestamps = windows.computeIfAbsent(userId, id -> new ArrayDeque<>());
        synchronized (timestamps) {
            long now = System.nanoTime();
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() >= windowNanos) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxMessages) {
                long waitNanos = windowNanos - (now - timestamps.peekFirst());
                return Math.max(1, TimeUnit.NANOSECONDS.toMillis(waitNanos));
            }
            timestamps.addLast(now);
            return 0;
        }
    }
}