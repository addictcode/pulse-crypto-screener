import { describe, expect, it } from 'vitest';

import { candleChart } from './candle-svg';
import { phraseHtml } from './event-rows';
import { isSharp, signalWords, since, tapeWords } from './event-text';
import type { SignalType } from './types';

const text = (w: { before: string; value: string; after: string }) => (w.before + w.value + w.after).replaceAll('\u00a0', ' ');

describe('an event in plain words', () => {
  it('names the number and what it is', () => {
    expect(text(signalWords({ type: 'PUMP', value: 5.32, direction: 1 }))).toBe('is up 5.3% in 5 min');
    expect(text(signalWords({ type: 'OPEN_INTEREST', value: 4, direction: -1 }))).toBe(': open positions shrank by 4.0% in 15 min');
    expect(text(signalWords({ type: 'FUNDING', value: 0.25, direction: -1 }))).toBe(': funding −0.250%, paid by bets on a fall');
    expect(signalWords({ type: 'LIQUIDATIONS', value: 640_000, direction: -1 }).tone).toBe('down');
    expect(text(tapeWords({ kind: 'DUMP_1M', value: -1.4 }))).toBe('is down 1.4% in 1 min');
    expect(tapeWords({ kind: 'LIQ_SHORTS', value: 200_000 }).tone).toBe('up');
    // a large order right at the price is not "0.00% away"
    expect(text(signalWords({ type: 'WALL', value: 0.001, direction: 1 }))).toBe('is <0.01% away from a large buy order');
  });

  it('keeps a number and its unit on one line', () => {
    expect(signalWords({ type: 'PUMP', value: 5, direction: 1 }).after).toBe(' in\u00a05\u00a0min');
  });

  it('has a phrase with a place for the number for every kind and direction', () => {
    for (const type of ['PUMP', 'DUMP', 'VOLUME', 'OPEN_INTEREST', 'FUNDING', 'LIQUIDATIONS', 'WALL'] as SignalType[]) {
      for (const direction of [-1, 0, 1]) expect(text(signalWords({ type, value: 1, direction })), type).not.toContain('{');
    }
  });

  it('reads as a sentence with the coin and without it', () => {
    const w = signalWords({ type: 'LIQUIDATIONS', value: 640_000, direction: -1 });
    expect(phraseHtml(w, 'WIF')).toMatch(/WIF<\/b>: <b/);
    expect(phraseHtml(w)).toMatch(/^<b class="ev-num down">\$640/);
    expect(phraseHtml(signalWords({ type: 'DUMP', value: 2, direction: -1 }))).toMatch(/^Is down </);
    expect(phraseHtml(w, '<img>')).not.toContain('<img>');
  });

  it('knows a sharp move from the rest', () => {
    expect([isSharp('PUMP'), isSharp('DUMP_1M'), isSharp('VOLUME')]).toEqual([true, true, false]);
  });

  it('counts time in the unit that reads best', () => {
    const now = 10 * 86_400_000;
    expect([since(now - 5_000, now), since(now - 60_000, now), since(now - 5 * 3_600_000, now), since(now - 3 * 86_400_000, now), since(now + 9_000, now)]).toEqual(['just now', '1 min ago', '5 h ago', '3 d ago', 'just now']);
  });
});

describe('the simple chart', () => {
  const candles = Array.from({ length: 60 }, (_, i) => ({ time: i * 60, open: 10, close: 10 + (i % 2 ? 1 : -1), high: 12, low: 8, volume: 1 }));

  it('marks the candles of the event', () => {
    const chart = candleChart(candles, { from: 50 * 60, to: 55 * 60 })!;
    expect(chart).toMatchObject({ high: 12, low: 8, marked: true });
    expect(chart.svg).toContain('class="cs-band" x="600.0" y="0" width="60.0"');
    expect(chart.svg).not.toContain('NaN');
  });

  it('marks nothing outside the period, and survives a flat or empty one', () => {
    expect(candleChart(candles, { from: -900, to: -600 })!.marked).toBe(false);
    expect(candleChart([], null)).toBeNull();
    expect(candleChart(candles.map((c) => ({ ...c, open: 5, close: 5, high: 5, low: 5 })), null)!.svg).not.toContain('NaN');
  });
});
