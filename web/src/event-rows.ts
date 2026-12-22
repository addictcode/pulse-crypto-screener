import './events.css';

import { signalWords, since, tapeWords, type Words } from './event-text';
import { base } from './format';
import type { Market } from './market';
import type { SignalType, TapeKind } from './types';

/** One line of the simple feed, on the feed itself and on the landing. */
export interface EventRow {
  key: string;
  time: number;
  symbol: string;
  kind: SignalType | TapeKind;
  words: Words;
  /** The stored signal behind it, so the coin's page can open on the same event. */
  id: number | null;
}

/** Newest first. The curated signals; without a server to store them (the demo), the live tape. */
export function eventRows(market: Pick<Market, 'signals' | 'tape'>, demo: boolean): EventRow[] {
  const rows: EventRow[] = demo
    ? market.tape.map((item) => ({ key: `t${item.time}:${item.symbol}:${item.kind}`, time: item.time, symbol: item.symbol, kind: item.kind, words: tapeWords(item), id: null }))
    : market.signals.map((s) => ({ key: `s${s.id}`, time: s.time, symbol: s.symbol, kind: s.type, words: signalWords(s), id: s.id }));
  return rows.sort((a, b) => b.time - a.time);
}

export const escapeHtml = (text: string) => text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

/** The phrase with its number coloured; `lead` puts the coin's name in front. */
export function phraseHtml(w: Words, lead = ''): string {
  const before = lead ? `<b class="ev-sym">${escapeHtml(lead)}</b>${w.before.startsWith(':') ? '' : ' '}${escapeHtml(w.before)}` : escapeHtml(capital(w.before.replace(/^: /, '')));
  return `${before}<b class="ev-num ${w.tone}">${escapeHtml(lead || w.before.replace(/^: /, '') ? w.value : capital(w.value))}</b>${escapeHtml(w.after)}`;
}

const capital = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);

/** A line without axes: it only says which way the last two hours went. */
export function sparkPath(points: number[], width = 120, height = 40): string {
  if (points.length < 2) return '';
  const min = Math.min(...points);
  const span = Math.max(...points) - min || 1;
  return points.map((v, i) => `${i ? 'L' : 'M'}${((i / (points.length - 1)) * width).toFixed(1)} ${(3 + (1 - (v - min) / span) * (height - 6)).toFixed(1)}`).join('');
}

export function rowHtml(row: EventRow, points: number[] | undefined, href: string, mark = ''): string {
  const spark = sparkPath(points ?? []);
  return (
    `<li class="ev-row" data-key="${escapeHtml(row.key)}"><a href="${escapeHtml(href)}">` +
    `<span class="ev-main"><span class="ev-text">${phraseHtml(row.words, base(row.symbol))}</span>` +
    `<span class="ev-meta"><time data-time="${row.time}">${since(row.time)}</time>${mark ? `, ${escapeHtml(mark)}` : ''}</span></span>` +
    `<svg class="ev-spark ${row.words.tone}" viewBox="0 0 120 40" preserveAspectRatio="none" aria-hidden="true">${spark ? `<path d="${spark}"/>` : ''}</svg></a></li>`
  );
}

/** Keeps "3 min ago" true without touching anything else. */
export function refreshTimes(root: ParentNode) {
  const now = Date.now();
  root.querySelectorAll<HTMLElement>('time[data-time]').forEach((el) => {
    const text = since(Number(el.dataset.time), now);
    if (el.textContent !== text) el.textContent = text;
  });
}
