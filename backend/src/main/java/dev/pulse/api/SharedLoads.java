package dev.pulse.api;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Lets one request load a value while the others asking for the same one wait for its answer.
 * Without it a popular pair whose cached history has just expired costs one exchange request per
 * visitor, and the few requests a second the exchange allows are gone.
 */
final class SharedLoads<V> {

    private final Map<String, CompletableFuture<V>> running = new ConcurrentHashMap<>();

    /** @param load reads the value; a failure reaches everyone who waited for it and is not remembered */
    V get(String key, Supplier<V> load) {
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> earlier = running.putIfAbsent(key, mine);
        if (earlier != null) {
            try {
                return earlier.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException cause ? cause : e;
            }
        }
        try {
            V value = load.get();
            mine.complete(value);
            return value;
        } catch (Throwable e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            running.remove(key, mine);
        }
    }
}
