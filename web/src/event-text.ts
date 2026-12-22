import { usd } from './format';
import { lang, t } from './i18n';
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

const comma = (text: string) => (lang === 'ru' ? text.replace('.', ',') : text);

/** Money the way it is said: "$640 тыс." in Russian, "$640K" elsewhere. */
export function money(v: number): string {
  if (lang !== 'ru') return usd(v);
  if (v >= 1e9) return `$${comma((v / 1e9).toFixed(1))} млрд`;
  if (v >= 1e6) return `$${comma((v / 1e6).toFixed(1))} млн`;
  if (v >= 1e3) return `$${Math.round(v / 1e3)} тыс.`;
  return `$${Math.round(v)}`;
}

const percent = (v: number, digits = 1) => `${comma(Math.abs(v).toFixed(digits))}%`;

/** `phrase` still holds {v}: the place of the number. */
function words(phrase: string, value: string, tone: Words['tone']): Words {
  const [before = '', after = ''] = phrase.split('{v}');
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
      return words(down ? t('is {v} away from a large sell order', { v: HOLE }) : t('is {v} away from a large buy order', { v: HOLE }), percent(s.value, 2), 'hot');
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
