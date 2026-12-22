package dev.pulse.explain;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/** Requests already made: one row a signal, with the words if they were good enough to show. */
@Repository
@RequiredArgsConstructor
class ExplanationStore {

    /** @param words null for a request that gave nothing usable */
    record Row(EventWriter.Words words) {
    }

    private final JdbcClient jdbc;

    Optional<Row> find(long signalId) {
        return jdbc.sql("select text_en, text_ru from signal_explanation where signal_id = :id")
                .param("id", signalId)
                .query((rs, n) -> new Row(rs.getString(1) == null ? null : new EventWriter.Words(rs.getString(1), rs.getString(2))))
                .optional();
    }

    void save(long signalId, EventWriter.Words words, String model, Instant askedAt) {
        jdbc.sql("""
                        insert into signal_explanation (signal_id, text_en, text_ru, model, asked_at)
                        values (:id, :en, :ru, :model, :at) on conflict (signal_id) do nothing""")
                .param("id", signalId)
                .param("en", words == null ? null : words.en())
                .param("ru", words == null ? null : words.ru())
                .param("model", model)
                .param("at", Timestamp.from(askedAt))
                .update();
    }

    int askedSince(Instant from) {
        return jdbc.sql("select count(*) from signal_explanation where asked_at >= :from")
                .param("from", Timestamp.from(from))
                .query(Integer.class)
                .single();
    }
}
