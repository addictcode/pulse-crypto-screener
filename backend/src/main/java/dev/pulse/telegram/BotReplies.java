package dev.pulse.telegram;

import java.util.List;

import dev.pulse.account.AccountService;
import lombok.extern.slf4j.Slf4j;

/** Sending to one chat: answers, messages that must arrive, and notes to the owner. */
@Slf4j
final class BotReplies {

    private final TelegramApi api;
    private final TelegramSender sender;
    private final AccountService accounts;
    /** Null while no owner is configured. */
    private final Long ownerChatId;

    BotReplies(TelegramApi api, TelegramSender sender, AccountService accounts, Long ownerChatId) {
        this.api = api;
        this.sender = sender;
        this.accounts = accounts;
        this.ownerChatId = ownerChatId;
    }

    /** Answers a message: tried once, the person is there and can ask again. */
    void send(long chatId, String html) {
        try {
            api.sendMessage(chatId, html);
        } catch (TelegramApi.Blocked e) {
            accounts.unsubscribe(chatId);
        } catch (RuntimeException e) {
            log.warn("Telegram: reply failed: {}", api.redact(e.getMessage()));
        }
    }

    void withButtons(long chatId, String html, List<List<TelegramApi.Button>> keyboard) {
        try {
            api.sendMessage(chatId, html, keyboard);
        } catch (TelegramApi.Blocked e) {
            accounts.unsubscribe(chatId);
        } catch (RuntimeException e) {
            log.warn("Telegram: reply failed: {}", api.redact(e.getMessage()));
        }
    }

    /** A message nobody will ask for again (a payment, an alert, a summary): tried a few times. */
    void deliver(long chatId, String html) {
        sender.deliver(chatId, html);
    }

    /** To the owner, on a thread of its own. Does nothing while no owner is configured. */
    void tellOwner(String thread, String text) {
        if (ownerChatId != null) {
            Thread.ofVirtual().name(thread).start(() -> send(ownerChatId, text));
        }
    }

    boolean isOwner(Long chatId) {
        return chatId != null && chatId.equals(ownerChatId);
    }
}
