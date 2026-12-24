package dev.pulse.telegram;

import static dev.pulse.telegram.BotTexts.w;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import dev.pulse.account.AccountService;
import dev.pulse.account.UserAccount;
import dev.pulse.alert.AlertService;
import dev.pulse.premium.PremiumService;
import lombok.RequiredArgsConstructor;

/** /forget: says what will be deleted and what stays, asks, and deletes. */
@RequiredArgsConstructor
final class BotForget {

    private final AccountService accounts;
    private final AlertService alerts;
    private final PremiumService premium;

    /** @param confirm whether there is anything to delete, and so a button to show */
    record Question(String text, boolean confirm) {
    }

    Question ask(long chat, boolean ru) {
        Optional<UserAccount> user = accounts.find(chat);
        if (user.isEmpty()) {
            return new Question(w(ru, "There is nothing to delete: no settings, coins or alerts of yours are stored.",
                    "Удалять нечего: твоих настроек, монет и алертов в базе нет.") + kept(chat, ru), false);
        }
        long id = user.get().getId();
        return new Question(w(ru, "<b>Delete everything about you?</b>\n\nThis goes for good:\n• signal settings, language, pause and quiet hours\n• coins on your watchlist: ",
                "<b>Удалить всё о тебе?</b>\n\nУйдёт насовсем:\n• настройки сигналов, язык, пауза и тихие часы\n• монеты в избранном: ")
                + accounts.watchlistOf(id).size()
                + w(ru, "\n• price alerts, waiting: ", "\n• ценовые алерты, ждут цены: ") + alerts.waitingFor(id).size()
                + w(ru, "\n• the subscription: no more messages", "\n• подписка: сообщений больше не будет")
                + kept(chat, ru)
                + w(ru, "\n\nOnly want a break? /stop keeps the settings.", "\n\nНужна только пауза? /stop сохранит настройки."), true);
    }

    static List<List<TelegramApi.Button>> buttons(boolean ru) {
        return List.of(List.of(new TelegramApi.Button(w(ru, "Delete", "Удалить"), "forget:yes"),
                new TelegramApi.Button(w(ru, "Keep", "Оставить"), "forget:no")));
    }

    /** @return the account's id, to drop what is held in memory under it; empty when there was none */
    Optional<Long> delete(long chat) {
        Optional<Long> id = accounts.forget(chat);
        id.ifPresent(alerts::forgotten);
        return id;
    }

    String deleted(long chat, boolean ru) {
        return w(ru, "Deleted. I no longer know you or write to you. /start begins from scratch.",
                "Удалено. Я больше тебя не знаю и не пишу. /start начнёт с нуля.") + kept(chat, ru);
    }

    /** Payments stay, and the person hears it before they decide. */
    private String kept(long chat, boolean ru) {
        long payments = premium.paymentsOf(chat);
        if (payments == 0) {
            return "";
        }
        return w(ru, "\n\nWhat stays: records of your payments (" + payments + "), with the chat number, the receipt number, the amount and the dates. They settle disputes and refunds.",
                "\n\nОстанется: записи об оплатах (" + payments + "), в них номер чата, номер платежа, сумма и даты. По ним решают споры и делают возврат.")
                + premium.activeUntil(chat, Instant.now()).map(until -> w(ru, " Premium you paid for stays with this chat.", " Оплаченный премиум останется за этим чатом.")).orElse("");
    }
}
