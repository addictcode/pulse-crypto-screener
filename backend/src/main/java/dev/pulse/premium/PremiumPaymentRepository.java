package dev.pulse.premium;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface PremiumPaymentRepository extends JpaRepository<PremiumPayment, Long> {

    Optional<PremiumPayment> findByChargeId(String chargeId);

    Optional<PremiumPayment> findFirstByTelegramChatIdAndRefundedAtIsNullOrderByActiveUntilDesc(long telegramChatId);

    /** The payments that stand, in the order they were recorded. */
    List<PremiumPayment> findByTelegramChatIdAndRefundedAtIsNullOrderById(long telegramChatId);

    long countByTelegramChatId(long telegramChatId);
}
