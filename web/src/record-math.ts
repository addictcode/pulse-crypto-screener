import type { OutcomeStats } from './types';

/** One horizon of one kind of signal, turned to face the way the signal pointed. */
export interface Followed {
  n: number;
  /** average move in the signal's direction, percent; negative when the price went against it */
  move: number;
  /** share of signals after which the price went the signal's way, 0..1 */
  share: number;
}

/**
 * "WIF dumped" pointing down and the price falling afterwards is the signal being right, so a
 * down signal's numbers are flipped. Signals without a direction have no right way to go.
 */
export function followed(stats: OutcomeStats, horizon: number): Followed | null {
  const cell = stats.horizons[horizon];
  if (!cell || stats.direction === 0 || cell.n === 0 || cell.avg === null || cell.upShare === null) return null;
  const up = stats.direction > 0;
  return { n: cell.n, move: up ? cell.avg : -cell.avg, share: up ? cell.upShare : 1 - cell.upShare };
}

/** Below this many the share swings by ten points either way on chance alone. */
export const FEW = 100;

/**
 * The same share on the archive: the hour after a signal, the half of the data kept aside for checking.
 * From research/signals-2026-10.md and, for the last two, research/oi-funding-2026-11.md.
 */
export const ARCHIVE: Array<{ type: string; label: string; share: number; n: number }> = [
  { type: 'PUMP', label: 'Pump', share: 0.44, n: 5_935 },
  { type: 'DUMP', label: 'Dump', share: 0.45, n: 5_454 },
  { type: 'VOLUME', label: 'Volume', share: 0.46, n: 21_685 },
  { type: 'OPEN_INTEREST', label: 'Open interest', share: 0.45, n: 1_844 },
  { type: 'FUNDING', label: 'Funding', share: 0.56, n: 583 },
];

/** Every directional signal at one horizon taken together, each kind weighted by its count. */
export function overall(all: OutcomeStats[], horizon: number): Followed | null {
  let n = 0;
  let move = 0;
  let share = 0;
  for (const stats of all) {
    const f = followed(stats, horizon);
    if (!f) continue;
    n += f.n;
    move += f.move * f.n;
    share += f.share * f.n;
  }
  return n === 0 ? null : { n, move: move / n, share: share / n };
}
