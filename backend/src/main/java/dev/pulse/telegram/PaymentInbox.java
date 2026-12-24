package dev.pulse.telegram;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * Payments and refunds that could not be recorded at once. In the database, so that a restart finds
 * them: Telegram forgets an update as soon as the bot asks for the next one.
 */
@Component
@RequiredArgsConstructor
class PaymentInbox {

    /** @param refund the Stars went back; false: they were taken */
    record Waiting(long id, long chatId, boolean refund, TelegramUpdate.Payment payment) {
    }

    private final JdbcClient jdbc;

    void keep(long chatId, boolean refund, TelegramUpdate.Payment payment) {
        jdbc.sql("""
                insert into payment_inbox (kind, telegram_chat_id, currency, amount, payload, charge_id)
                values (:kind, :chat, :currency, :amount, :payload, :charge)
                on conflict (charge_id, kind) do nothing""")
                .param("kind", refund ? "REFUND" : "PAYMENT")
                .param("chat", chatId)
                .param("currency", payment.currency())
                .param("amount", payment.amount())
                .param("payload", payment.payload())
                .param("charge", payment.chargeId())
                .update();
    }

    List<Waiting> waiting() {
        return jdbc.sql("select id, telegram_chat_id, kind, currency, amount, payload, charge_id from payment_inbox order by id")
                .query((row, n) -> new Waiting(row.getLong("id"), row.getLong("telegram_chat_id"), "REFUND".equals(row.getString("kind")),
                        new TelegramUpdate.Payment(row.getString("currency"), row.getInt("amount"), row.getString("payload"), row.getString("charge_id"))))
                .list();
    }

    void done(long id) {
        jdbc.sql("delete from payment_inbox where id = :id").param("id", id).update();
    }
}
