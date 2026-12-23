package dev.pulse.ask;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * How many answers the model may still give today (UTC). The day's total is in the database, so a
 * restart does not hand out a new budget; who asked is only in memory and forgotten with the day.
 */
@Component
@RequiredArgsConstructor
class AskLimits {

    /** More people than this in a day: the rest get answers written by rules. */
    static final int MAX_PEOPLE = 100_000;

    private final JdbcClient jdbc;
    private final Map<String, Integer> asked = new HashMap<>();
    private LocalDate day;

    synchronized int left(String who, int limit, Instant now) {
        turnDay(now);
        return Math.max(0, limit - asked.getOrDefault(who, 0));
    }

    /** Takes one question from the person's share; false when it is used up. */
    synchronized boolean take(String who, int limit, Instant now) {
        turnDay(now);
        int used = asked.getOrDefault(who, 0);
        if (used >= limit || used == 0 && asked.size() >= MAX_PEOPLE) {
            return false;
        }
        asked.put(who, used + 1);
        return true;
    }

    /** Gives a question back when nobody was asked after all. */
    synchronized void giveBack(String who, Instant now) {
        turnDay(now);
        asked.computeIfPresent(who, (k, used) -> used > 1 ? used - 1 : null);
    }

    /** Takes one request from everybody's budget. Failed requests count too: an outage must not become a storm of retries. */
    boolean takeFromAll(int limit, Instant now) {
        if (limit <= 0) {
            return false;
        }
        return jdbc.sql("""
                        insert into ai_question_day as d (day, asked) values (:day, 1)
                        on conflict (day) do update set asked = d.asked + 1 where d.asked < :limit""")
                .param("day", Date.valueOf(LocalDate.ofInstant(now, ZoneOffset.UTC)))
                .param("limit", limit)
                .update() == 1;
    }

    private void turnDay(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        if (!today.equals(day)) {
            asked.clear();
            day = today;
        }
    }
}
