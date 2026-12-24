package com.krikbuzz.backend.simulator;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallService.NewBall;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Component
public class BallGenerator {

    public static final int MAX_WICKETS = 10;
    public static final int MAX_LEGAL_BALLS = 120;

    // Batting order is the array order. Bowlers are always indices 6-10.
    private static final String[] TEAM_A_XI = {
            "R. Verma", "S. Kapoor", "V. Malhotra", "A. Nair", "K. Iyer", "H. Mehta",
            "R. Jadhav", "K. Rao", "M. Khan", "S. Reddy", "J. Bhatt"
    };

    private static final String[] TEAM_B_XI = {
            "T. Hall", "M. Brooks", "S. Carter", "G. Mitchell", "M. Turner", "T. Walsh",
            "A. Hughes", "P. Cooper", "M. Ellis", "A. Foster", "J. Hayes"
    };

    private static final int TEAM_A_CAPTAIN = 2;
    private static final int TEAM_A_KEEPER = 3;
    private static final int TEAM_B_CAPTAIN = 2;
    private static final int TEAM_B_KEEPER = 4;

    public static final class InningsState {
        private final int innings;
        private int legalBalls;
        private int wickets;
        private int striker = 0;
        private int nonStriker = 1;
        private int nextBatsman = 2;

        private InningsState(int innings) {
            this.innings = innings;
        }

        public int innings() {
            return innings;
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

    // ---------- roster ----------

    /** Batting order of the side batting in the given innings (odd innings: team A, even: team B). */
    public List<String> battingOrder(int innings) {
        return List.of(battingXi(innings));
    }

    public List<String> fieldingXi(int innings) {
        return List.of(fieldingTeam(innings));
    }

    public String captain(int innings) {
        return innings % 2 == 1 ? TEAM_A_XI[TEAM_A_CAPTAIN] : TEAM_B_XI[TEAM_B_CAPTAIN];
    }

    public String wicketKeeper(int innings) {
        return innings % 2 == 1 ? TEAM_A_XI[TEAM_A_KEEPER] : TEAM_B_XI[TEAM_B_KEEPER];
    }

    // ---------- innings state ----------

    public InningsState newInnings(int innings) {
        return new InningsState(innings);
    }

    public InningsState restore(int innings, List<Ball> balls) {
        InningsState state = new InningsState(innings);
        for (Ball b : balls) {
            apply(state, b.getRuns(), b.getExtras(), b.getExtraType(),
                    Boolean.TRUE.equals(b.getWicket()), Boolean.TRUE.equals(b.getLegalDelivery()));
        }
        return state;
    }

    public boolean isComplete(InningsState s) {
        return s.wickets >= MAX_WICKETS || s.legalBalls >= MAX_LEGAL_BALLS;
    }

    // ---------- delivery generation ----------

    public NewBall generate(String matchId, InningsState s) {
        String[] batting = battingXi(s.innings);
        String[] bowling = bowlers(s.innings);

        String batsman = batting[s.striker];
        int over = s.legalBalls / 6;
        int ballSlot = s.legalBalls % 6 + 1;
        String bowler = bowling[over % bowling.length];
        String lead = bowler + " to " + batsman + ", ";

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double roll = rnd.nextDouble() * 100.0;

        if (roll < 4.0) {
            return build(matchId, s, over, ballSlot, 0, 1, "WIDE", false, null, null, false,
                    batsman, bowler, lead + "wide!");
        }
        if (roll < 6.0) {
            int bat = batRuns(rnd);
            return build(matchId, s, over, ballSlot, bat, 1, "NO_BALL", false, null, null, false,
                    batsman, bowler, lead + "no-ball! " + describe(bat));
        }
        if (roll < 7.5) {
            int by = pick(rnd, 1, 1, 1, 2, 4);
            return build(matchId, s, over, ballSlot, 0, by, "BYE", false, null, null, true,
                    batsman, bowler, lead + by + (by == 1 ? " bye" : " byes"));
        }
        if (roll < 10.0) {
            int lb = pick(rnd, 1, 1, 2);
            return build(matchId, s, over, ballSlot, 0, lb, "LEG_BYE", false, null, null, true,
                    batsman, bowler, lead + lb + (lb == 1 ? " leg bye" : " leg byes"));
        }
        if (roll < 15.0) {
            String type = wicketType(rnd);
            String fielder = fielderFor(type, s.innings, bowler, rnd);
            return build(matchId, s, over, ballSlot, 0, 0, null, true, type, fielder, true,
                    batsman, bowler, lead + "OUT! " + wicketText(type, bowler, fielder));
        }

        int bat = batRuns(rnd);
        return build(matchId, s, over, ballSlot, bat, 0, null, false, null, null, true,
                batsman, bowler, lead + describe(bat));
    }

    public void apply(InningsState s, int runs, int extras, String extraType, boolean wicket, boolean legal) {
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

    private String[] battingXi(int innings) {
        return innings % 2 == 1 ? TEAM_A_XI : TEAM_B_XI;
    }

    private String[] fieldingTeam(int innings) {
        return innings % 2 == 1 ? TEAM_B_XI : TEAM_A_XI;
    }

    private String fieldingKeeper(int innings) {
        return innings % 2 == 1 ? TEAM_B_XI[TEAM_B_KEEPER] : TEAM_A_XI[TEAM_A_KEEPER];
    }

    private String[] bowlers(int innings) {
        return Arrays.copyOfRange(fieldingTeam(innings), 6, 11);
    }

    private NewBall build(String matchId, InningsState s, int over, int ballSlot, int runs, int extras,
                          String extraType, boolean wicket, String wicketType, String fielder, boolean legal,
                          String batsman, String bowler, String commentary) {
        return new NewBall(matchId, s.innings, over, ballSlot, runs, extras, extraType,
                wicket, wicketType, fielder, batsman, bowler, commentary, legal);
    }

    private int batRuns(ThreadLocalRandom rnd) {
        double r = rnd.nextDouble() * 100.0;
        if (r < 38.0) return 0;
        if (r < 68.0) return 1;
        if (r < 77.0) return 2;
        if (r < 78.5) return 3;
        if (r < 91.5) return 4;
        return 6;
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

    /** Stumpings are always by the wicketkeeper; catches are occasionally caught-and-bowled. */
    private String fielderFor(String type, int innings, String bowler, ThreadLocalRandom rnd) {
        String[] fielding = fieldingTeam(innings);
        return switch (type) {
            case "STUMPED" -> fieldingKeeper(innings);
            case "CAUGHT" -> rnd.nextInt(100) < 10 ? bowler : randomExcluding(fielding, bowler, rnd);
            case "RUN_OUT" -> randomExcluding(fielding, bowler, rnd);
            default -> null;
        };
    }

    private String randomExcluding(String[] pool, String excluded, ThreadLocalRandom rnd) {
        String pick;
        do {
            pick = pool[rnd.nextInt(pool.length)];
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