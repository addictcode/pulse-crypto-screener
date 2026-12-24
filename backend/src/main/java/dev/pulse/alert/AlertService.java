package dev.pulse.alert;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentSkipListMap;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.RequiredArgsConstructor;

/**
 * Price alerts per user. The alerts still waiting are also kept in memory: the watcher looks at
 * them every couple of seconds and should not ask the database each time.
 */
@Service
@RequiredArgsConstructor
public class AlertService {

    private final PriceAlertRepository repository;
    private final Map<Long, PriceAlert> waiting = new ConcurrentSkipListMap<>();

    @EventListener(ApplicationReadyEvent.class)
    @Transactional(readOnly = true)
    public void load() {
        repository.findByFiredAtIsNull().stream().map(PriceAlertEntity::toAlert).forEach(a -> waiting.put(a.id(), a));
    }

    /** Every alert that has not fired yet, across all users. */
    public List<PriceAlert> waiting() {
        return List.copyOf(waiting.values());
    }

    @Transactional(readOnly = true)
    public List<PriceAlert> waitingFor(long userId) {
        return repository.findByUserIdAndFiredAtIsNullOrderBySymbolAscLevelDesc(userId).stream()
                .map(PriceAlertEntity::toAlert)
                .toList();
    }

    /**
     * @param price the current price, which decides the side the alert fires from
     * @param max   how many waiting alerts this person may have
     * @throws AlertRejected when the alert makes no sense or there are too many
     */
    @Transactional
    public PriceAlert create(long userId, String symbol, double level, double price, int max) {
        if (level <= 0 || Double.isNaN(level) || Double.isInfinite(level)) {
            throw new AlertRejected(AlertRejected.Reason.NOT_A_PRICE, "The level has to be a positive price.");
        }
        if (level == price) {
            throw new AlertRejected(AlertRejected.Reason.CURRENT_PRICE, "That is the current price.");
        }
        if (repository.countByUserIdAndFiredAtIsNull(userId) >= max) {
            throw new AlertRejected(AlertRejected.Reason.LIMIT, "That is the limit of " + max + " alerts. Remove one with /unalert first.");
        }
        boolean duplicate = repository.findByUserIdAndSymbolAndFiredAtIsNull(userId, symbol).stream()
                .anyMatch(a -> a.getLevel() == level);
        if (duplicate) {
            throw new AlertRejected(AlertRejected.Reason.DUPLICATE, "There is already an alert at that price.");
        }
        PriceAlert created = repository.save(PriceAlertEntity.of(userId, symbol, level, level > price)).toAlert();
        afterCommit(() -> waiting.put(created.id(), created));
        return created;
    }

    /** @return false when the user has no waiting alert with this id */
    @Transactional
    public boolean remove(long userId, long id) {
        var found = repository.findByIdAndUserIdAndFiredAtIsNull(id, userId);
        found.ifPresent(alert -> {
            repository.delete(alert);
            afterCommit(() -> waiting.remove(id));
        });
        return found.isPresent();
    }

    /** @return how many alerts were removed */
    @Transactional
    public int removeFor(long userId, String symbol) {
        List<PriceAlertEntity> found = repository.findByUserIdAndSymbolAndFiredAtIsNull(userId, symbol);
        repository.deleteAll(found);
        afterCommit(() -> found.forEach(alert -> waiting.remove(alert.getId())));
        return found.size();
    }

    /** The person and their alerts are gone from the database: stop watching the prices for them. */
    public void forgotten(long userId) {
        waiting.values().removeIf(alert -> alert.userId() == userId);
    }

    /** @return the alerts marked now: without those removed or already fired in the meantime */
    @Transactional
    public Set<Long> markFired(Collection<Long> ids, Instant at) {
        Set<Long> marked = new HashSet<>();
        for (PriceAlertEntity alert : repository.findAllById(ids)) {
            if (alert.getFiredAt() == null) {
                alert.fire(at);
                marked.add(alert.getId());
            }
        }
        afterCommit(() -> ids.forEach(waiting::remove));
        return marked;
    }

    /**
     * The list in memory follows the database one change at a time, and only once the change is
     * committed. Reading the whole list again inside the transaction would miss what others are
     * saving at the same moment, and an alert missing from it never fires.
     */
    private static void afterCommit(Runnable change) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                change.run();
            }
        });
    }
}
