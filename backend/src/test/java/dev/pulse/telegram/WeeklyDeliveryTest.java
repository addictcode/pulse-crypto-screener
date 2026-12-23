package dev.pulse.telegram;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import dev.pulse.account.AccountService;
import dev.pulse.signal.SignalHistory;

class WeeklyDeliveryTest {

    /** Monday, nine in the morning. */
    private static final ZonedDateTime MONDAY = ZonedDateTime.of(2026, 11, 2, 9, 5, 0, 0, ZoneOffset.UTC);

    @Test
    void aMomentWithoutTheDatabaseDoesNotEndTheWeeklySummaries() {
        AccountService accounts = mock(AccountService.class);
        when(accounts.weeklyDue(any())).thenThrow(new DataAccessResourceFailureException("no database")).thenReturn(List.of());
        WeeklyDelivery weekly = new WeeklyDelivery(9, true, accounts, mock(SignalHistory.class), null);

        assertThatCode(() -> weekly.sendIfDue(MONDAY)).doesNotThrowAnyException();
        weekly.sendIfDue(MONDAY.plusMinutes(1));

        verify(accounts, times(2)).weeklyDue(any());
    }
}
