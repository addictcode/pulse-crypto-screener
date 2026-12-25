package dev.pulse.stream;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.json.JsonMapper;

/**
 * One tick's changed rows, each written to JSON once however many browsers want it: a message for
 * one browser is then put together from ready pieces, which costs next to nothing.
 */
final class DeltaFrame {

    private final long ts;
    private final Map<String, String> rows = new LinkedHashMap<>();

    DeltaFrame(long ts, List<Map<String, Object>> partials, JsonMapper mapper) {
        this.ts = ts;
        partials.forEach(partial -> rows.put((String) partial.get("symbol"), mapper.writeValueAsString(partial)));
    }

    boolean isEmpty() {
        return rows.isEmpty();
    }

    /** Every row, as {@link StreamMessage.Delta} would be written. */
    String all() {
        return message(rows.values());
    }

    /** Only these pairs; null when none of them changed. */
    String only(Collection<String> symbols) {
        List<String> mine = symbols.stream().map(rows::get).filter(row -> row != null).toList();
        return mine.isEmpty() ? null : message(mine);
    }

    private String message(Collection<String> some) {
        return "{\"ts\":" + ts + ",\"rows\":[" + String.join(",", some) + "],\"type\":\"delta\"}";
    }
}
