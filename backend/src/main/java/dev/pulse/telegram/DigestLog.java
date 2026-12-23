package dev.pulse.telegram;

import java.sql.Date;
import java.time.LocalDate;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/** Which days' digests have gone to the channel. In the database, because the bot forgets it in a restart. */
@Component
@RequiredArgsConstructor
class DigestLog {

    private final JdbcClient jdbc;

    /** True for the first caller of the day. */
    boolean claim(LocalDate day) {
        return jdbc.sql("insert into digest_day (day) values (:day) on conflict (day) do nothing")
                .param("day", Date.valueOf(day))
                .update() == 1;
    }

    /** The digest did not go out after all. */
    void release(LocalDate day) {
        jdbc.sql("delete from digest_day where day = :day").param("day", Date.valueOf(day)).update();
    }
}
