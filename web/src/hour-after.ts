import { t } from './i18n';
import type { SignalType, TapeKind } from './types';

/**
 * How much further than in an ordinary hour the price travels on average in the hour after a
 * signal, whichever way: a copy of dev.pulse.signal.HourAfter, where the study is named. Kinds the
 * study found nothing for, or could not measure, are null. parity.json keeps the two in step.
 */
export const HOUR_AFTER: Record<SignalType, number | null> = {
  PUMP: 1.8, DUMP: 1.6, VOLUME: 1.3, OPEN_INTEREST: 2.4, FUNDING: null, LIQUIDATIONS: null, WALL: null,
};

/** The tape's looser events were not measured, except the five-minute moves: their rule is the signals' own. */
function measured(kind: SignalType | TapeKind, stored: boolean): number | null {
  if (stored) return HOUR_AFTER[kind as SignalType];
  return kind === 'PUMP_5M' ? HOUR_AFTER.PUMP : kind === 'DUMP_5M' ? HOUR_AFTER.DUMP : null;
}

/** One sentence, or "" where there is nothing measured to say. `stored`: a signal, not a line of the tape. */
export function hourAfterText(kind: SignalType | TapeKind, stored: boolean, number: (text: string) => string = (text) => text): string {
  const times = measured(kind, stored);
  return times === null ? '' : t('In the hour after such an event the price travels {n} times further than usual on average, up or down.', { n: number(times.toFixed(1)) });
}
