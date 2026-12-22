import type { CandleDto } from './types';

const W = 720;
const H = 340;
const PAD = 28;

export interface CandleChart {
  svg: string;
  high: number;
  low: number;
  /** Whether the event's moment is on this chart. */
  marked: boolean;
}

/**
 * The simple page's chart: candles, the event's moment as a lighter band and nothing else. Drawn
 * as four paths, so 170 candles are four elements. `from` and `to` are seconds, like the candles.
 */
export function candleChart(candles: CandleDto[], event: { from: number; to: number } | null): CandleChart | null {
  if (candles.length < 2) return null;
  const step = W / candles.length;
  const high = Math.max(...candles.map((c) => c.high));
  const low = Math.min(...candles.map((c) => c.low));
  const y = (v: number) => PAD + ((high - v) / (high - low || 1)) * (H - 2 * PAD);
  const paths = { up: ['', ''], down: ['', ''] };
  candles.forEach((c, i) => {
    const side = c.close >= c.open ? 'up' : 'down';
    const middle = (i + 0.5) * step;
    const top = y(Math.max(c.open, c.close));
    const height = Math.max(1.5, y(Math.min(c.open, c.close)) - top);
    const width = step * 0.64;
    paths[side][0] += `M${middle.toFixed(1)} ${y(c.high).toFixed(1)}V${y(c.low).toFixed(1)}`;
    paths[side][1] += `M${(middle - width / 2).toFixed(1)} ${top.toFixed(1)}h${width.toFixed(1)}v${height.toFixed(1)}h${(-width).toFixed(1)}z`;
  });
  // every candle the event touches; a five-minute event on hourly candles is one candle wide
  const length = candles[1].time - candles[0].time;
  const touched = event ? candles.map((c, i) => (c.time < event.to && c.time + length > event.from ? i : -1)).filter((i) => i >= 0) : [];
  const band = touched.length ? `<rect class="cs-band" x="${(touched[0] * step).toFixed(1)}" y="0" width="${(touched.length * step).toFixed(1)}" height="${H}"/>` : '';
  const draw = (side: 'up' | 'down') => (paths[side][0] ? `<path class="cs-wick ${side}" d="${paths[side][0]}"/><path class="cs-body ${side}" d="${paths[side][1]}"/>` : '');
  return { svg: `<svg viewBox="0 0 ${W} ${H}" preserveAspectRatio="none" aria-hidden="true">${band}${draw('up')}${draw('down')}</svg>`, high, low, marked: touched.length > 0 };
}
