import { type Candle, CLOSES_KEPT, HOUR_STEPS, usualHourMove } from './metrics';

const STEP_MS = 5 * 60_000;

/** dev.pulse.market.HourMoves in the browser: a little over a day of one pair's five-minute closes. */
export class HourMoves {
  private readonly closes = new Map<number, number>();
  private newest = 0;
  private known: { at: number; usual: number | null } | null = null;

  /** Only the last minute of each five is kept. */
  minute(openTime: number, close: number) {
    const end = openTime + 60_000;
    if (end % STEP_MS === 0) this.put(end / STEP_MS, close);
  }

  /** Five-minute candles of the day before; what arrived live meanwhile stays. */
  day(bars: Candle[], now: number) {
    for (const c of bars) {
      const step = c.openTime / STEP_MS + 1;
      if (step * STEP_MS <= now && !this.closes.has(step)) this.put(step, c.close);
    }
    this.known = null;
  }

  usual(): number | null {
    if (this.known?.at !== this.newest) {
      const line = Array.from({ length: CLOSES_KEPT }, (_, i) => this.closes.get(this.newest - CLOSES_KEPT + 1 + i) ?? null);
      this.known = { at: this.newest, usual: usualHourMove(line) };
    }
    return this.known.usual;
  }

  private put(step: number, close: number) {
    if (step <= this.newest - CLOSES_KEPT || !(close > 0)) return;
    this.closes.set(step, close);
    if (step > this.newest) {
      this.newest = step;
      for (const old of this.closes.keys()) if (old <= step - CLOSES_KEPT) this.closes.delete(old);
    }
    if (step <= this.newest - HOUR_STEPS) this.known = null;
  }
}
