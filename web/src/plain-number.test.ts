import { afterEach, describe, expect, it, vi } from 'vitest';

/** The language is read once, when the module loads. */
async function speaking(lang: 'en' | 'ru') {
  vi.resetModules();
  vi.stubGlobal('localStorage', { getItem: () => JSON.stringify(lang), setItem: () => undefined });
  return import('./plain-number');
}
/** Non-breaking spaces shown as "_" so a failure can be read. */
const seen = (text: string) => text.replaceAll('\u00a0', '_');

afterEach(() => vi.unstubAllGlobals());

describe('numbers on the public pages', () => {
  it('are written the Russian way in Russian', async () => {
    const { money, percentText, priceText } = await speaking('ru');
    expect([43_345.8, 1_234_567.8, 12.3, 0.8421, 0.0000123, null].map((v) => seen(priceText(v)))).toEqual(['43_345,8', '1_234_567,8', '12,30', '0,8421', '0,0000123', '–']);
    expect([20e9, 544_123_000, 15_100_000, 640_400, 950].map((v) => seen(money(v)))).toEqual(['$20,00_млрд', '$544,1_млн', '$15,1_млн', '$640_тыс.', '$950']);
    expect([percentText(3.634), percentText(-0.5), percentText(null)]).toEqual(['+3,63%', '−0,50%', '–']);
  });

  it('stay as they were in English', async () => {
    const { localNumbers, money, percentText, priceText } = await speaking('en');
    expect([priceText(43_345.8), money(544_123_000), percentText(3.634), localNumbers('$1.5M')]).toEqual(['43,345.8', '$544.1M', '+3.63%', '$1.5M']);
  });

  it('are rewritten inside a text of the server, once and for all', async () => {
    const { ruNumbers } = await speaking('ru');
    const once = ruNumbers('Сейчас 43,345.8. Оборот $20.00B, закрыто $244.7K, цена 0.8421, рост на 2,1%, 60 329 событий, в 1,3-2,4 раза');
    expect(seen(once)).toBe('Сейчас 43_345,8. Оборот $20,00_млрд, закрыто $245_тыс., цена 0,8421, рост на 2,1%, 60 329 событий, в 1,3-2,4 раза');
    expect(ruNumbers(once)).toBe(once);
  });

  it('leave versions, times and names alone', async () => {
    const { ruNumbers } = await speaking('ru');
    for (const text of ['1.2.3', '1000PEPE', '$500', '12:30', 'WIF']) expect(ruNumbers(text)).toBe(text);
  });
});
