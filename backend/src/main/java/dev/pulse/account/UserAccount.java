package dev.pulse.account;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A person using Pulse. For now that is only the owner, known by their Telegram chat;
 * a login for the web UI would add columns here, not a new model.
 */
@Entity
@Table(name = "app_user")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    private Long id;

    @Column(name = "telegram_chat_id", unique = true)
    private Long telegramChatId;

    @Column(name = "created_at", nullable = false)
    @Setter(AccessLevel.NONE)
    private Instant createdAt;

    /** No signals are delivered before this moment. */
    @Column(name = "muted_until")
    private Instant mutedUntil;

    /** Deliver only signals for symbols on the watchlist. */
    @Column(name = "watchlist_only", nullable = false)
    private boolean watchlistOnly;

    /** False after /stop or once the person blocked the bot; settings are kept either way. */
    @Column(name = "subscribed", nullable = false)
    private boolean subscribed;

    /** "en" or "ru" when the person chose with /lang; null follows their Telegram app. */
    @Column(name = "lang", length = 2)
    private String lang;

    /** The Monday summary of the week; on unless the person turned it off. */
    @Column(name = "weekly", nullable = false)
    private boolean weekly = true;

    @Column(name = "weekly_sent_at")
    private Instant weeklySentAt;

    @Column(name = "quiet_from")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Integer quietFrom;

    @Column(name = "quiet_to")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Integer quietTo;

    @Column(name = "utc_offset_min")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Integer utcOffsetMinutes;

    /** Null when signals may come at any hour. */
    public QuietHours getQuiet() {
        return quietFrom == null || quietTo == null || utcOffsetMinutes == null ? null
                : new QuietHours(quietFrom, quietTo, utcOffsetMinutes);
    }

    public void setQuiet(QuietHours quiet) {
        quietFrom = quiet == null ? null : quiet.from();
        quietTo = quiet == null ? null : quiet.to();
        utcOffsetMinutes = quiet == null ? null : quiet.offsetMinutes();
    }

    /** Nothing is sent now: a pause or the person's quiet hours. */
    boolean silentAt(Instant now) {
        QuietHours quiet = getQuiet();
        return mutedUntil != null && now.isBefore(mutedUntil) || quiet != null && quiet.covers(now);
    }

    public static UserAccount forTelegram(long chatId) {
        UserAccount user = new UserAccount();
        user.telegramChatId = chatId;
        user.createdAt = Instant.now();
        user.subscribed = true;
        return user;
    }
}
