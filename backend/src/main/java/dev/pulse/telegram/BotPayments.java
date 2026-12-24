package dev.pulse.telegram;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import dev.pulse.account.AccountService;
import dev.pulse.explain.ExplainService;
import dev.pulse.premium.PremiumProperties;
import dev.pulse.premium.PremiumService;
import lombok.extern.slf4j.Slf4j;

/** Premium in Telegram Stars: the offer with its invoice, the pre-checkout answer, the payment, /paysupport. */
@Slf4j
final class BotPayments {

    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY_RU =
            DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT).withZone(ZoneOffset.UTC);

    private final PremiumService premium;
    private final ExplainService explain;
    private final AccountService accounts;
    private final PaymentInbox inbox;
    private final BotReplies replies;
    private final TelegramApi api;
    /** When to look into the inbox again; only the polling thread touches these two. */
    private long nextRetry;
    private int failures;
    /** Charges the owner has been told about, so a long outage is one message and not one per attempt. */
    private final Set<String> unrecorded = ConcurrentHashMap.newKeySet();

    BotPayments(PremiumService premium, ExplainService explain, AccountService accounts, PaymentInbox inbox, BotReplies replies, TelegramApi api) {
        this.premium = premium;
        this.explain = explain;
        this.accounts = accounts;
        this.inbox = inbox;
        this.replies = replies;
        this.api = api;
    }

    /** What premium gives and, when it is on sale, an invoice in Stars. Switched off, it only says so. */
    void offer(long chat, boolean ru) {
        PremiumProperties p = premium.properties();
        if (!premium.enabled()) {
            replies.send(chat, ru ? "Премиум не продаётся. Pulse бесплатный, и то, что есть сейчас, бесплатным останется."
                    : "Premium is not on sale. Pulse is free, and what you get now stays free.");
            return;
        }
        StringBuilder text = new StringBuilder("<b>").append(TelegramFormat.escape(p.title())).append("</b>\n");
        premium.perks(ru, explain.aiEnabled()).forEach(perk -> text.append("• ").append(TelegramFormat.escape(perk)).append('\n'));
        text.append('\n').append(p.priceStars()).append(ru ? " Stars, дней: " : " Stars for ").append(p.days()).append(ru ? "." : " days.");
        premium.activeUntil(chat, Instant.now()).ifPresent(until -> text.append(ru ? " Твой премиум до " : " Yours runs until ")
                .append(day(until, ru)).append(ru ? " UTC, новая оплата добавит срок." : " UTC; paying now adds to it."));
        text.append(ru ? "\n<i>Вопросы по оплате: /paysupport.</i>" : "\n<i>Questions about a payment: /paysupport.</i>");
        replies.send(chat, text.toString());
        try {
            api.sendInvoice(chat, p.title(), p.description(), PremiumProperties.PAYLOAD, p.title() + ", " + p.days() + " days", p.priceStars());
        } catch (RuntimeException e) {
            log.warn("Telegram: invoice failed: {}", api.redact(e.getMessage()));
        }
    }

    void answerPreCheckout(TelegramUpdate.PreCheckout query, boolean allowed) {
        boolean ok = allowed && premium.acceptable(query.payload(), query.currency(), query.amount());
        try {
            api.answerPreCheckoutQuery(query.id(), ok, ok ? null : "This invoice is no longer valid. Send /premium for a new one.");
        } catch (RuntimeException e) {
            log.warn("Telegram: pre-checkout answer failed: {}", api.redact(e.getMessage()));
        }
    }

    /**
     * A payment or a refund from Telegram. One that cannot be recorded goes to the inbox, so the
     * messages behind it do not wait.
     *
     * @throws RuntimeException when the inbox does not take it either: then Telegram has to keep it
     */
    void accept(long chat, TelegramUpdate.Payment payment, boolean refund) {
        try {
            process(chat, payment, refund);
        } catch (RuntimeException e) {
            inbox.keep(chat, refund, payment);
            failures = 0;
            nextRetry = 0;
        }
    }

    /** Tries the inbox again, less and less often while it keeps failing. Never throws. */
    void retryKept(long now) {
        if (now < nextRetry) {
            return;
        }
        boolean failed = false;
        try {
            for (PaymentInbox.Waiting w : inbox.waiting()) {
                try {
                    process(w.chatId(), w.payment(), w.refund());
                    inbox.done(w.id());
                } catch (RuntimeException e) {
                    // the next one may be fine
                    failed = true;
                }
            }
        } catch (RuntimeException e) {
            log.warn("Telegram: the payment inbox could not be read: {}", e.toString());
            failed = true;
        }
        failures = failed ? failures + 1 : 0;
        nextRetry = now + Math.min(60_000, 1_000L << Math.min(failures, 6));
    }

    private void process(long chat, TelegramUpdate.Payment payment, boolean refund) {
        if (refund) {
            onRefund(chat, payment);
        } else {
            onPayment(chat, payment);
        }
    }

    /** The Stars went back: the days of this payment end. Telegram may say it twice, people hear it once. */
    private void onRefund(long chat, TelegramUpdate.Payment payment) {
        if (!PremiumProperties.PAYLOAD.equals(payment.payload()) || !"XTR".equals(payment.currency())) {
            log.warn("Telegram: refund to chat {} for an unknown invoice ({} {})", chat, payment.amount(), payment.currency());
            return;
        }
        if (!premium.refund(chat, payment.chargeId(), payment.amount(), Instant.now())) {
            return;
        }
        boolean ru = russian(chat);
        String rest = premium.activeUntil(chat, Instant.now())
                .map(until -> ru ? " Премиум по остальным оплатам действует до " + day(until, true) + " UTC." : " Premium from your other payments runs until " + day(until, false) + " UTC.")
                .orElse(ru ? " Премиум по этой оплате закончился, бесплатное осталось как было." : " The premium it bought has ended; everything free stays as it was.");
        replies.deliver(chat, (ru ? "Возвращено Stars: " + payment.amount() + "." : payment.amount() + " Stars are back with you.") + rest);
        replies.tellOwner("telegram-premium", "Premium: " + payment.amount() + " Stars went back to chat " + chat
                + ". Charge <code>" + TelegramFormat.escape(payment.chargeId()) + "</code>");
    }

    /** /refund, the owner's only: shows the payment and asks. Nothing goes back before the button. */
    void askRefund(long owner, String chargeId, boolean ru) {
        if (chargeId == null) {
            replies.send(owner, ru ? "Так: /refund и номер оплаты. Номер был в сообщении об оплате." : "Use /refund and the charge id. The id is in the message about the payment.");
            return;
        }
        PremiumService.Paid paid = premium.payment(chargeId).orElse(null);
        if (paid == null) {
            replies.send(owner, ru ? "Оплаты с таким номером нет." : "There is no payment with this id.");
            return;
        }
        if (paid.refunded()) {
            replies.send(owner, ru ? "Эта оплата уже возвращена." : "This payment has been refunded already.");
            return;
        }
        replies.withButtons(owner, ru
                ? "Вернуть оплату?\n\nЧат: " + paid.chatId() + "\nStars: " + paid.stars() + "\nОплачено: " + day(paid.paidAt(), true)
                        + "\n\nStars уйдут обратно покупателю, дни премиума по этой оплате снимутся. Отменить возврат нельзя."
                : "Refund this payment?\n\nChat: " + paid.chatId() + "\nStars: " + paid.stars() + "\nPaid: " + day(paid.paidAt(), false)
                        + "\n\nThe Stars go back to the buyer and the premium days of this payment end. A refund cannot be undone.",
                List.of(List.of(new TelegramApi.Button(ru ? "Вернуть " + paid.stars() + " Stars" : "Refund " + paid.stars() + " Stars", "refund:" + paid.id()),
                        new TelegramApi.Button(ru ? "Не возвращать" : "Keep it", "refund:no"))));
    }

    /** The button under {@link #askRefund}. @return what to write in place of the question */
    String refund(String id, boolean ru) {
        if (id.equals("no")) {
            return ru ? "Оплата осталась, Stars не возвращались." : "The payment stays, no Stars went back.";
        }
        PremiumService.Paid paid = premium.payment(Long.parseLong(id)).orElseThrow();
        if (paid.refunded()) {
            return ru ? "Эта оплата уже возвращена." : "This payment has been refunded already.";
        }
        try {
            api.refundStarPayment(paid.chatId(), paid.chargeId());
        } catch (RuntimeException e) {
            log.warn("Telegram: refund of {} failed: {}", paid.chargeId(), api.redact(e.getMessage()));
            return ru ? "Telegram не подтвердил возврат, премиум не тронут. Попробуй ещё раз, дважды Stars не уйдут: /refund " + TelegramFormat.escape(paid.chargeId())
                    : "Telegram did not confirm the refund, premium is untouched. Try again, the Stars cannot go back twice: /refund " + TelegramFormat.escape(paid.chargeId());
        }
        // Telegram may also send refunded_payment for this; whichever comes second changes nothing
        accept(paid.chatId(), new TelegramUpdate.Payment("XTR", paid.stars(), PremiumProperties.PAYLOAD, paid.chargeId()), true);
        return ru ? "Возвращено Stars: " + paid.stars() + ", чат " + paid.chatId() + "." : paid.stars() + " Stars went back to chat " + paid.chatId() + ".";
    }

    /** The chat's language without making an account: the person may have said /forget. */
    private boolean russian(long chat) {
        return accounts.find(chat).map(user -> "ru".equals(user.getLang())).orElse(false);
    }

    /** The Stars are taken: record the period, thank the buyer, tell the owner. */
    private void onPayment(long chat, TelegramUpdate.Payment payment) {
        if (!PremiumProperties.PAYLOAD.equals(payment.payload()) || !"XTR".equals(payment.currency())) {
            log.warn("Telegram: payment from chat {} for an unknown invoice ({} {})", chat, payment.amount(), payment.currency());
            return;
        }
        Instant until;
        try {
            until = premium.recordPayment(chat, payment.chargeId(), payment.amount(), Instant.now());
        } catch (RuntimeException e) {
            log.error("Telegram: payment {} from chat {} is not recorded yet, it will be tried again: {}", payment.chargeId(), chat, e.toString());
            if (unrecorded.add(payment.chargeId())) {
                replies.tellOwner("telegram-premium", "Premium: chat " + chat + " paid " + payment.amount() + " Stars, but the payment could not be recorded. "
                        + "I keep trying and write again when it is. Charge <code>" + TelegramFormat.escape(payment.chargeId()) + "</code>");
            }
            throw e;
        }
        unrecorded.remove(payment.chargeId());
        if (premium.payment(payment.chargeId()).filter(PremiumService.Paid::refunded).isPresent()) {
            log.info("Telegram: payment {} was refunded before it was recorded", payment.chargeId());
            return;
        }
        boolean ru = russian(chat);
        replies.deliver(chat, ru ? "Спасибо! Премиум включён до " + day(until, true) + " UTC." : "Thank you! Premium is on until " + day(until, false) + " UTC.");
        replies.tellOwner("telegram-premium", "Premium: chat " + chat + " paid " + payment.amount() + " Stars, until " + DAY.format(until)
                + " UTC. Charge <code>" + TelegramFormat.escape(payment.chargeId()) + "</code>");
    }

    /** Telegram asks every bot that sells to answer /paysupport; the owner gets the message. */
    void support(long chat, TelegramUpdate update, boolean ru) {
        replies.send(chat, ru ? "Напиши, что не так с оплатой, в том же сообщении, что и /paysupport, например "
                + "<code>/paysupport списалось дважды</code>. Владелец прочитает и ответит здесь, возврат приходит в Stars."
                : "Write what went wrong with the payment in the same message as /paysupport, e.g. "
                + "<code>/paysupport paid twice</code>. The owner reads it and answers here; refunds go back in Stars.");
        String text = update.text().trim();
        if (text.contains(" ")) {
            replies.tellOwner("telegram-support", "Payment support from chat " + chat + (update.username() == null ? "" : " (@" + update.username() + ")")
                    + ":\n" + TelegramFormat.escape(text.substring(text.indexOf(' ') + 1)));
        }
    }

    private static String day(Instant at, boolean ru) {
        return (ru ? DAY_RU : DAY).format(at);
    }
}
