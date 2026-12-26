package com.krikbuzz.backend.support;

import org.springframework.jdbc.core.JdbcTemplate;

public final class TestData {

    private TestData() {
    }

    /** Removes every trace of a throw-away match so shared-database audits stay clean. */
    public static void deleteMatch(JdbcTemplate jdbc, String matchId) {
        jdbc.update("update matches set active_cycle_id = null where id = ?", matchId);
        jdbc.update("delete from predictions where match_id = ?", matchId);
        jdbc.update("delete from chat_messages where match_id = ?", matchId);
        jdbc.update("delete from balls where match_id = ?", matchId);
        jdbc.update("delete from innings where match_id = ?", matchId);
        jdbc.update("delete from match_cycles where match_id = ?", matchId);
        jdbc.update("delete from matches where id = ?", matchId);
    }
}