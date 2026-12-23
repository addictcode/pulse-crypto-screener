import { t } from './i18n';
import { comma, money } from './plain-number';
import type { Signal, SignalType, TapeItem, TapeKind } from './types';

/**
 * An event in plain words for people who do not trade: "BTC is up 5.3% in 5 min", with the number
 * apart so a page can colour it. A phrase that starts with a colon follows the name without a space.
 */
export interface Words {
  before: string;
  value: string;
  after: string;
  tone: 'up' | 'down' | 'hot';
}

const percent = (v: number, digits = 1) => `${comma(Math.abs(v).toFixed(digits))}%`;

/** How far a large order is: never "0.00%", which reads as an error. */
const distance = (v: number) => (Math.abs(v) < 0.005 ? `<${comma('0.01')}%` : percent(v, 2));

/** `phrase` still holds {v}: the place of the number. */
function words(phrase: string, value: string, tone: Words['tone']): Words {
  // "in 5 min" stays on one line
  const [before = '', after = ''] = phrase.replace(/(\S+) (\d+) (?=\p{L})/gu, '$1\u00a0$2\u00a0').split('{v}');
  return { before, value, after, tone };
}

const HOLE = '{v}';

export function signalWords(s: Pick<Signal, 'type' | 'value' | 'direction'>): Words {
  const down = s.direction < 0;
  switch (s.type) {
    case 'PUMP':
      return words(t('is up {v} in {n} min', { v: HOLE, n: 5 }), percent(s.value), 'up');
    case 'DUMP':
      return words(t('is down {v} in {n} min', { v: HOLE, n: 5 }), percent(s.value), 'down');
    case 'VOLUME':
      return words(t('trades {v} times more than usual', { v: HOLE }), comma(s.value.toFixed(1)), 'hot');
    case 'OPEN_INTEREST':
      return words(down ? t(': open positions shrank by {v} in {n} min', { v: HOLE, n: 15 }) : t(': open positions grew by {v} in {n} min', { v: HOLE, n: 15 }), percent(s.value), 'hot');
    case 'FUNDING':
      return words(down ? t(': funding {v}, paid by bets on a fall', { v: HOLE }) : t(': funding {v}, paid by bets on a rise', { v: HOLE }), `${down ? '−' : '+'}${percent(s.value, 3)}`, 'hot');
    case 'LIQUIDATIONS':
      return liquidated(down, s.value);
    case 'WALL':
      return words(down ? t('is {v} away from a large sell order', { v: HOLE }) : t('is {v} away from a large buy order', { v: HOLE }), distance(s.value), 'hot');
  }
}

function liquidated(longs: boolean, value: number): Words {
  return longs
    ? words(t(': {v} of bets on a rise closed by force in {n} min', { v: HOLE, n: 5 }), money(value), 'down')
    : words(t(': {v} of bets on a fall closed by force in {n} min', { v: HOLE, n: 5 }), money(value), 'up');
}

/** The demo has no stored signals: its feed is made of the live tape. */
export function tapeWords(item: Pick<TapeItem, 'kind' | 'value'>): Words {
  const minutes = item.kind.endsWith('_1M') ? 1 : 5;
  switch (item.kind) {
    case 'PUMP_1M':
    case 'PUMP_5M':
      return words(t('is up {v} in {n} min', { v: HOLE, n: minutes }), percent(item.value), 'up');
    case 'DUMP_1M':
    case 'DUMP_5M':
      return words(t('is down {v} in {n} min', { v: HOLE, n: minutes }), percent(item.value), 'down');
    case 'VOLUME':
      return signalWords({ type: 'VOLUME', value: item.value, direction: 0 });
    case 'OI_UP':
    case 'OI_DOWN':
      return signalWords({ type: 'OPEN_INTEREST', value: item.value, direction: item.kind === 'OI_UP' ? 1 : -1 });
    case 'LIQ_LONGS':
    case 'LIQ_SHORTS':
      return liquidated(item.kind === 'LIQ_LONGS', item.value);
  }
}

/** A fast move of the price, for the filter "sharp moves". */
export const isSharp = (kind: SignalType | TapeKind) => /^(PUMP|DUMP)/.test(kind);

export function since(time: number, now = Date.now()): string {
  const minutes = Math.max(0, Math.floor((now - time) / 60_000));
  if (minutes < 1) return t('just now');
  if (minutes < 60) return t('{n} min ago', { n: minutes });
  if (minutes < 48 * 60) return t('{n} h ago', { n: Math.floor(minutes / 60) });
  return t('{n} d ago', { n: Math.floor(minutes / 1440) });
}
