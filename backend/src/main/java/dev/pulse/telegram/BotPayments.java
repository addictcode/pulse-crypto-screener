package dev.pulse.telegram;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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
    private final BotReplies replies;
    private final TelegramApi api;
    /** Charges the owner has been told about, so a long outage is one message and not one per attempt. */
    private final Set<String> unrecorded = ConcurrentHashMap.newKeySet();

    BotPayments(PremiumService premium, ExplainService explain, AccountService accounts, BotReplies replies, TelegramApi api) {
        this.premium = premium;
        this.explain = explain;
        this.accounts = accounts;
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

    /** The Stars are taken: record the period, thank the buyer, tell the owner. */
    void onPayment(long chat, TelegramUpdate.Payment payment) {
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
        boolean ru = "ru".equals(accounts.telegramUser(chat).getLang());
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
