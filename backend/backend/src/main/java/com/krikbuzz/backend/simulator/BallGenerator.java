package com.krikbuzz.backend.simulator;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallService.NewBall;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.simulator.TeamRosters.Squad;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Component
public class BallGenerator {

    public static final int MAX_WICKETS = 10;

    /** Percent chances per delivery, bat-run weights for [0,1,2,3,4,6], and a baseline run rate. */
    private record Profile(double wide, double noBall, double bye, double legBye, double wicket,
                           double[] bat, double baseRunRate) {
    }

    private static final Profile T20_PROFILE =
            new Profile(4.0, 2.0, 1.5, 2.5, 5.0, new double[]{38, 30, 9, 1.5, 13, 8.5}, 8.0);
    private static final Profile ODI_PROFILE =
            new Profile(3.0, 1.0, 1.2, 1.8, 3.0, new double[]{50, 31, 7, 0.8, 8, 3.2}, 5.8);
    private static final Profile TEST_PROFILE =
            new Profile(0.8, 1.0, 1.0, 1.2, 2.0, new double[]{58, 24, 6, 0.8, 9, 2.2}, 3.2);

    private static final int[] BAT_RUNS = {0, 1, 2, 3, 4, 6};

    private final TeamRosters rosters;

    public BallGenerator(TeamRosters rosters) {
        this.rosters = rosters;
    }

    public static final class InningsState {
        private final int innings;
        private final String battingTeam;
        private final String bowlingTeam;
        private final MatchFormat format;
        private final Integer target;
        private final Squad battingSquad;
        private final Squad bowlingSquad;
        private int legalBalls;
        private int wickets;
        private int runs;
        private int striker = 0;
        private int nonStriker = 1;
        private int nextBatsman = 2;

        private InningsState(int innings, String battingTeam, String bowlingTeam, MatchFormat format,
                             Integer target, Squad battingSquad, Squad bowlingSquad) {
            this.innings = innings;
            this.battingTeam = battingTeam;
            this.bowlingTeam = bowlingTeam;
            this.format = format;
            this.target = target;
            this.battingSquad = battingSquad;
            this.bowlingSquad = bowlingSquad;
        }

        public int innings() {
            return innings;
        }

        public String battingTeam() {
            return battingTeam;
        }

        public String bowlingTeam() {
            return bowlingTeam;
        }

        public int runs() {
            return runs;
        }

        public int legalBalls() {
            return legalBalls;
        }

        public int wickets() {
            return wickets;
        }

        /** Index into the batting order of the batter on strike. */
        public int striker() {
            return striker;
        }

        /** Index into the batting order of the non-striker. */
        public int nonStriker() {
            return nonStriker;
        }
    }

    // ---------------------------------------------------------------- state

    public InningsState newInnings(int innings, String battingTeam, String bowlingTeam,
                                   MatchFormat format, Integer target) {
        return new InningsState(innings, battingTeam, bowlingTeam, format, target,
                rosters.squad(battingTeam), rosters.squad(bowlingTeam));
    }

    /** Rebuilds the exact crease/strike state by replaying the stored deliveries. */
    public InningsState restore(int innings, String battingTeam, String bowlingTeam, MatchFormat format,
                                Integer target, List<Ball> balls) {
        InningsState state = newInnings(innings, battingTeam, bowlingTeam, format, target);
        for (Ball b : balls) {
            apply(state, b.getRuns(), b.getExtras(), b.getExtraType(),
                    Boolean.TRUE.equals(b.getWicket()), Boolean.TRUE.equals(b.getLegalDelivery()));
        }
        return state;
    }

    /**
     * Applies one delivery: totals, wicket and incoming batter, strike change after odd runs
     * (byes and leg-byes included) and at the end of every over.
     */
    public void apply(InningsState s, int runs, int extras, String extraType, boolean wicket, boolean legal) {
        s.runs += runs + extras;
        if (legal) {
            s.legalBalls++;
        }

        int runsRun = switch (extraType == null ? "" : extraType) {
            case "BYE", "LEG_BYE" -> runs + extras;
            case "WIDE", "NO_BALL" -> runs + extras - 1;
            default -> runs;
        };

        if (wicket) {
            s.wickets++;
            if (s.wickets < MAX_WICKETS) {
                s.striker = s.nextBatsman++;
            }
        } else if (runsRun % 2 != 0) {
            swapStrike(s);
        }

        if (legal && s.legalBalls % 6 == 0) {
            swapStrike(s);
        }
    }

    private void swapStrike(InningsState s) {
        int tmp = s.striker;
        s.striker = s.nonStriker;
        s.nonStriker = tmp;
    }

    // ---------------------------------------------------------------- generation

    public NewBall generate(String matchId, InningsState s) {
        Profile p = profile(s.format);
        List<String> bowlers = s.bowlingSquad.bowlers();

        String batsman = s.battingSquad.players().get(s.striker);
        int over = s.legalBalls / 6;
        int ballSlot = s.legalBalls % 6 + 1;
        String bowler = bowlers.get(over % bowlers.size()); // bowler changes after every completed over
        String lead = bowler + " to " + batsman + ", ";

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double tempo = tempo(s, p);
        double[] phase = phase(s.format, over); // [boundary factor, wicket factor]
        double wicketP = p.wicket() * phase[1] * (0.8 + 0.2 * tempo);

        double roll = rnd.nextDouble() * 100.0;
        double edge = p.wide();
        if (roll < edge) {
            return build(matchId, s, over, ballSlot, 0, 1, "WIDE", false, null, null, false,
                    batsman, bowler, lead + "wide!");
        }
        edge += p.noBall();
        if (roll < edge) {
            int bat = batRuns(rnd, p, tempo, phase);
            return build(matchId, s, over, ballSlot, bat, 1, "NO_BALL", false, null, null, false,
                    batsman, bowler, lead + "no-ball! " + describe(bat));
        }
        edge += p.bye();
        if (roll < edge) {
            int by = pick(rnd, 1, 1, 1, 2, 4);
            return build(matchId, s, over, ballSlot, 0, by, "BYE", false, null, null, true,
                    batsman, bowler, lead + by + (by == 1 ? " bye" : " byes"));
        }
        edge += p.legBye();
        if (roll < edge) {
            int lb = pick(rnd, 1, 1, 2);
            return build(matchId, s, over, ballSlot, 0, lb, "LEG_BYE", false, null, null, true,
                    batsman, bowler, lead + lb + (lb == 1 ? " leg bye" : " leg byes"));
        }
        edge += wicketP;
        if (roll < edge) {
            String type = wicketType(rnd);
            String fielder = fielderFor(type, s, bowler, rnd);
            return build(matchId, s, over, ballSlot, 0, 0, null, true, type, fielder, true,
                    batsman, bowler, lead + "OUT! " + wicketText(type, bowler, fielder));
        }

        int bat = batRuns(rnd, p, tempo, phase);
        return build(matchId, s, over, ballSlot, bat, 0, null, false, null, null, true,
                batsman, bowler, lead + describe(bat));
    }

    private Profile profile(MatchFormat format) {
        return switch (format) {
            case T20 -> T20_PROFILE;
            case ODI -> ODI_PROFILE;
            case TEST -> TEST_PROFILE;
        };
    }

    /** Required rate vs baseline when chasing in a limited-overs innings (1.0 = neutral). */
    private double tempo(InningsState s, Profile p) {
        if (s.target == null || !s.format.isLimitedOvers()) {
            return 1.0;
        }
        int ballsLeft = s.format.ballsPerInnings() - s.legalBalls;
        if (ballsLeft <= 0) {
            return 1.0;
        }
        double required = Math.max(0, s.target - s.runs) * 6.0 / ballsLeft;
        return Math.min(2.0, Math.max(0.5, required / p.baseRunRate()));
    }

    /** Powerplay / middle / death-overs factors for boundaries and wickets. */
    private double[] phase(MatchFormat format, int over) {
        if (format == MatchFormat.T20) {
            if (over < 6) return new double[]{1.15, 0.9};
            if (over >= 16) return new double[]{1.3, 1.25};
        } else if (format == MatchFormat.ODI) {
            if (over < 10) return new double[]{1.1, 0.9};
            if (over >= 40) return new double[]{1.35, 1.2};
        }
        return new double[]{1.0, 1.0};
    }

    private int batRuns(ThreadLocalRandom rnd, Profile p, double tempo, double[] phase) {
        double[] w = p.bat().clone();
        double boundary = phase[0] * Math.pow(tempo, 0.8);
        w[0] *= Math.pow(tempo, -0.6);
        w[4] *= boundary;
        w[5] *= boundary;

        double total = 0;
        for (double v : w) total += v;
        double r = rnd.nextDouble() * total;
        double cumulative = 0;
        for (int i = 0; i < w.length; i++) {
            cumulative += w[i];
            if (r < cumulative) return BAT_RUNS[i];
        }
        return 0;
    }

    private NewBall build(String matchId, InningsState s, int over, int ballSlot, int runs, int extras,
                          String extraType, boolean wicket, String wicketType, String fielder, boolean legal,
                          String batsman, String bowler, String commentary) {
        return new NewBall(matchId, s.innings, over, ballSlot, runs, extras, extraType,
                wicket, wicketType, fielder, batsman, bowler, commentary, legal);
    }

    private int pick(ThreadLocalRandom rnd, int... options) {
        return options[rnd.nextInt(options.length)];
    }

    private String wicketType(ThreadLocalRandom rnd) {
        int r = rnd.nextInt(100);
        if (r < 30) return "BOWLED";
        if (r < 75) return "CAUGHT";
        if (r < 87) return "LBW";
        if (r < 95) return "RUN_OUT";
        return "STUMPED";
    }

    /** Stumpings are by the wicketkeeper; catches are occasionally caught-and-bowled. */
    private String fielderFor(String type, InningsState s, String bowler, ThreadLocalRandom rnd) {
        List<String> fielding = s.bowlingSquad.players();
        return switch (type) {
            case "STUMPED" -> s.bowlingSquad.keeper();
            case "CAUGHT" -> rnd.nextInt(100) < 10 ? bowler : randomExcluding(fielding, bowler, rnd);
            case "RUN_OUT" -> randomExcluding(fielding, bowler, rnd);
            default -> null;
        };
    }

    private String randomExcluding(List<String> pool, String excluded, ThreadLocalRandom rnd) {
        String pick;
        do {
            pick = pool.get(rnd.nextInt(pool.size()));
        } while (pick.equals(excluded));
        return pick;
    }

    private String wicketText(String type, String bowler, String fielder) {
        return switch (type) {
            case "BOWLED" -> "Bowled!";
            case "CAUGHT" -> bowler.equals(fielder) ? "Caught and bowled!" : "Caught by " + fielder + "!";
            case "LBW" -> "LBW!";
            case "RUN_OUT" -> "Run out by " + fielder + "!";
            default -> "Stumped by " + fielder + "!";
        };
    }

    private String describe(int runs) {
        return switch (runs) {
            case 0 -> "Dot ball";
            case 1 -> "Single";
            case 2 -> "Two runs";
            case 3 -> "Three runs";
            case 4 -> "Four runs!";
            default -> "Six runs!";
        };
    }
}