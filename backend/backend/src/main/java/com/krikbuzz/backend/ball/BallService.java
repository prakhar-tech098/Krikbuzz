package com.krikbuzz.backend.ball;

import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.repository.MatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Service
@RequiredArgsConstructor
public class BallService {

    public record NewBall(
            String matchId,
            int innings,
            int overNumber,
            int ballNumber,
            int runs,
            int extras,
            String extraType,
            boolean wicket,
            String wicketType,
            String fielder,
            String batsman,
            String bowler,
            String commentary,
            boolean legalDelivery
    ) {
    }

    private final BallRepository ballRepository;
    private final MatchRepository matchRepository;
    private final MatchLifecycleService lifecycle;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * One transaction, under the match row lock: validate the match accepts deliveries, allocate seq,
     * save the ball, update innings totals and (if the innings or match ends) the match state.
     * The ball event is published before any state event so clients see the last ball first.
     */
    @Transactional
    public Ball recordBall(NewBall in) {
        Match match = matchRepository.findByIdForUpdate(in.matchId())
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + in.matchId()));

        lifecycle.assertAcceptingDeliveries(match, in.innings());

        // Monotonic across admin resets: never reuse a seq that clients may already have seen.
        long issued = match.getSeqCounter() == null ? 0L : match.getSeqCounter();
        long nextSeq = Math.max(issued, ballRepository.findMaxSeq(in.matchId())) + 1;
        match.setSeqCounter(nextSeq);

        Ball ball = Ball.builder()
                .matchId(in.matchId())
                .seq(nextSeq)
                .innings(in.innings())
                .overNumber(in.overNumber())
                .ballNumber(in.ballNumber())
                .runs(in.runs())
                .extras(in.extras())
                .extraType(in.extraType())
                .wicket(in.wicket())
                .wicketType(in.wicketType())
                .fielder(in.fielder())
                .batsman(in.batsman())
                .bowler(in.bowler())
                .commentary(in.commentary())
                .legalDelivery(in.legalDelivery())
                .build();

        Ball saved = ballRepository.saveAndFlush(ball);
        eventPublisher.publishEvent(new BallRecordedEvent(saved));
        lifecycle.afterDelivery(match, saved);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<Ball> getBallsAfter(String matchId, long since) {
        return ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, since);
    }

    @Transactional(readOnly = true)
    public List<Ball> getBallsAfter(String matchId, long since, int limit) {
        return ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, since, PageRequest.of(0, limit));
    }

    /** The most recent {@code limit} balls, in ascending sequence order. */
    @Transactional(readOnly = true)
    public List<Ball> getLastBalls(String matchId, int limit) {
        List<Ball> newestFirst = new ArrayList<>(
                ballRepository.findByMatchIdOrderBySeqDesc(matchId, PageRequest.of(0, limit)));
        Collections.reverse(newestFirst);
        return newestFirst;
    }

    @Transactional(readOnly = true)
    public List<Ball> getInningsBalls(String matchId, int innings) {
        return ballRepository.findByMatchIdAndInningsOrderBySeqAsc(matchId, innings);
    }

    @Transactional(readOnly = true)
    public long getLastSeq(String matchId) {
        return ballRepository.findMaxSeq(matchId);
    }

    @Transactional(readOnly = true)
    public Integer getLatestInnings(String matchId) {
        return ballRepository.findMaxInnings(matchId);
    }
}