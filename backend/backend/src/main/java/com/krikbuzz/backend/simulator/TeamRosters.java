package com.krikbuzz.backend.simulator;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class TeamRosters {

    public record Squad(String team, List<String> players, int captainIndex, int keeperIndex) {

        public String captain() {
            return players.get(captainIndex);
        }

        public String keeper() {
            return players.get(keeperIndex);
        }

        /** The five bowlers used by the simulator (one over each in rotation). */
        public List<String> bowlers() {
            return players.subList(6, 11);
        }
    }

    private final Map<String, Squad> squads = new HashMap<>();

    public TeamRosters() {
        add(new Squad("India", List.of("R. Verma", "S. Kapoor", "V. Malhotra", "A. Nair", "K. Iyer", "H. Mehta",
                "R. Jadhav", "K. Rao", "M. Khan", "S. Reddy", "J. Bhatt"), 2, 3));
        add(new Squad("Australia", List.of("T. Hall", "M. Brooks", "S. Carter", "G. Mitchell", "M. Turner", "T. Walsh",
                "A. Hughes", "P. Cooper", "M. Ellis", "A. Foster", "J. Hayes"), 2, 4));
    }

    private void add(Squad squad) {
        squads.put(squad.team().toLowerCase(Locale.ROOT), squad);
    }

    public Squad squad(String team) {
        Squad squad = squads.get(team.toLowerCase(Locale.ROOT));
        if (squad == null) {
            throw new IllegalArgumentException("No simulator roster for team: " + team);
        }
        return squad;
    }
}