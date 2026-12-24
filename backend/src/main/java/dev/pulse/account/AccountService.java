package dev.pulse.account;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.pulse.signal.SignalType;
import lombok.RequiredArgsConstructor;

/**
 * Per-user preferences. Every method takes a user id, never "the owner": the single-user
 * setup lives in the Telegram layer, not here.
 */
@Service
@RequiredArgsConstructor
public class AccountService {

    private final UserAccountRepository users;
    private final SignalPreferenceRepository preferences;
    private final WatchlistItemRepository watchlist;

    @Transactional
    public UserAccount telegramUser(long chatId) {
        return users.findByTelegramChatId(chatId).orElseGet(() -> users.save(UserAccount.forTelegram(chatId)));
    }

    /** Someone who wrote to the bot without /start: may set things up, gets no signals until /start. */
    @Transactional
    public UserAccount visitor(long chatId) {
        return users.findByTelegramChatId(chatId).orElseGet(() -> {
            UserAccount user = UserAccount.forTelegram(chatId);
            user.setSubscribed(false);
            return users.save(user);
        });
    }

    /** The account of a chat, if it has one. Never creates it: after /forget there must be nothing. */
    @Transactional(readOnly = true)
    public Optional<UserAccount> find(long chatId) {
        return users.findByTelegramChatId(chatId);
    }

    /**
     * Deletes the account with everything that belongs to it: the preferences, the watchlist and the
     * alerts go with the row (foreign keys with a cascade). Payments are kept apart and stay.
     *
     * @return the id the account had, empty when there was none
     */
    @Transactional
    public Optional<Long> forget(long chatId) {
        Optional<UserAccount> user = users.findByTelegramChatId(chatId);
        user.ifPresent(users::delete);
        return user.map(UserAccount::getId);
    }

    @Transactional
    public void setQuiet(long userId, QuietHours quiet) {
        users.findById(userId).orElseThrow().setQuiet(quiet);
    }

    /** Whether signals may be sent to this chat right now: asked again for those that had to wait. */
    @Transactional(readOnly = true)
    public boolean receiving(long chatId, Instant now) {
        return users.findByTelegramChatId(chatId).filter(u -> u.isSubscribed() && !u.silentAt(now)).isPresent();
    }

    /** Everyone who still wants signals. */
    @Transactional(readOnly = true)
    public List<DeliverySettings> telegramRecipients() {
        return users.findByTelegramChatIdIsNotNullAndSubscribedTrue().stream().map(this::settings).toList();
    }

    /**
     * @return true for a new chat or one coming back after /stop, false if it was subscribed already.
     *         A new account is created subscribed, so it has to be told apart before it exists.
     */
    @Transactional
    public boolean subscribe(long chatId) {
        UserAccount user = users.findByTelegramChatId(chatId).orElse(null);
        if (user == null) {
            users.save(UserAccount.forTelegram(chatId));
            return true;
        }
        boolean was = user.isSubscribed();
        user.setSubscribed(true);
        return !was;
    }

    /** Whether this chat has ever started the bot. */
    @Transactional(readOnly = true)
    public boolean known(long chatId) {
        return users.findByTelegramChatId(chatId).isPresent();
    }

    /** null goes back to following the person's Telegram app. */
    @Transactional
    public void setLang(long chatId, String lang) {
        telegramUser(chatId).setLang(lang);
    }

    @Transactional
    public void setWeekly(long chatId, boolean on) {
        telegramUser(chatId).setWeekly(on);
    }

    /**
     * Subscribers who want the weekly summary and have not had one in the last six days. In someone's
     * quiet hours they are not due yet.
     */
    @Transactional(readOnly = true)
    public List<UserAccount> weeklyDue(Instant now) {
        Instant before = now.minus(Duration.ofDays(6));
        return users.findByTelegramChatIdIsNotNullAndSubscribedTrue().stream()
                .filter(UserAccount::isWeekly)
                .filter(u -> u.getQuiet() == null || !u.getQuiet().covers(now))
                .filter(u -> u.getWeeklySentAt() == null || u.getWeeklySentAt().isBefore(before))
                .toList();
    }

    @Transactional
    public void weeklySent(long userId, Instant at) {
        users.findById(userId).ifPresent(u -> u.setWeeklySentAt(at));
    }

    @Transactional(readOnly = true)
    public List<String> watchlistOf(long userId) {
        return watchlist.findByUserIdOrderBySymbol(userId).stream().map(WatchlistItem::getSymbol).toList();
    }

    /** /stop, or Telegram telling us the person blocked the bot. Unknown chats are left alone. */
    @Transactional
    public void unsubscribe(long chatId) {
        users.findByTelegramChatId(chatId).ifPresent(user -> user.setSubscribed(false));
    }

    @Transactional(readOnly = true)
    public boolean subscribed(long userId) {
        return users.findById(userId).filter(UserAccount::isSubscribed).isPresent();
    }

    @Transactional(readOnly = true)
    public long subscribers() {
        return users.countBySubscribedTrue();
    }

    @Transactional(readOnly = true)
    public DeliverySettings settings(long userId) {
        return settings(users.findById(userId).orElseThrow());
    }

    @Transactional
    public void setEnabled(long userId, SignalType type, boolean enabled) {
        preference(userId, type).setEnabled(enabled);
    }

    /**
     * @throws IllegalArgumentException when the threshold is looser than the system floor
     */
    @Transactional
    public void setThreshold(long userId, SignalType type, Double threshold) {
        if (threshold != null && !type.isAllowedThreshold(threshold)) {
            throw new IllegalArgumentException("threshold below the system floor of " + type.floor());
        }
        preference(userId, type).setThreshold(threshold);
    }

    @Transactional
    public Instant mute(long userId, Duration duration) {
        Instant until = duration == null ? null : Instant.now().plus(duration);
        users.findById(userId).orElseThrow().setMutedUntil(until);
        return until;
    }

    @Transactional
    public void setWatchlistOnly(long userId, boolean watchlistOnly) {
        users.findById(userId).orElseThrow().setWatchlistOnly(watchlistOnly);
    }

    public enum Watched { ADDED, ALREADY, FULL }

    /** @param max how many symbols this person may keep; a longer list from before the limit stays */
    @Transactional
    public Watched watch(long userId, String symbol, int max) {
        if (watchlist.existsByUserIdAndSymbol(userId, symbol)) {
            return Watched.ALREADY;
        }
        if (watchlist.countByUserId(userId) >= max) {
            return Watched.FULL;
        }
        watchlist.save(WatchlistItem.of(userId, symbol));
        return Watched.ADDED;
    }

    /** @return false if the symbol was not on the watchlist */
    @Transactional
    public boolean unwatch(long userId, String symbol) {
        return watchlist.deleteByUserIdAndSymbol(userId, symbol) > 0;
    }

    private SignalPreference preference(long userId, SignalType type) {
        return preferences.findByUserId(userId).stream()
                .filter(p -> p.getType() == type)
                .findFirst()
                .orElseGet(() -> preferences.save(SignalPreference.defaults(userId, type)));
    }

    private DeliverySettings settings(UserAccount user) {
        Set<SignalType> disabled = EnumSet.noneOf(SignalType.class);
        Map<SignalType, Double> thresholds = new EnumMap<>(SignalType.class);
        for (SignalPreference p : preferences.findByUserId(user.getId())) {
            if (!p.isEnabled()) {
                disabled.add(p.getType());
            }
            if (p.getThreshold() != null) {
                thresholds.put(p.getType(), p.getThreshold());
            }
        }
        Set<String> symbols = watchlist.findByUserIdOrderBySymbol(user.getId()).stream()
                .map(WatchlistItem::getSymbol)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return new DeliverySettings(user.getId(), user.getTelegramChatId(), user.getMutedUntil(), user.isWatchlistOnly(),
                symbols, disabled, thresholds, user.getLang(), user.getQuiet());
    }
}
