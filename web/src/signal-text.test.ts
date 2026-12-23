import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { Signal } from './types';

const liquidations = { type: 'LIQUIDATIONS', symbol: 'BTCUSDT', value: 7_300_000, direction: -1, title: 'BTC: $7.3M of longs liquidated in 5 min' } as Signal;

async function titleIn(lang: string) {
  vi.stubGlobal('localStorage', { getItem: () => JSON.stringify(lang), setItem: () => undefined });
  return (await import('./signal-text')).signalTitle(liquidations);
}

describe('the headline of a liquidation signal', () => {
  beforeEach(() => vi.resetModules());

  it('writes the sum the Russian way in Russian', async () => {
    expect(await titleIn('ru')).toBe('BTC: $7,3\u00a0млн лонгов ликвидировано за 5 минут');
  });

  it('keeps the words of the backend in English', async () => {
    expect(await titleIn('en')).toBe(liquidations.title);
  });
});
