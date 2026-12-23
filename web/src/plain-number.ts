import { pct, px, usd } from './format';
import { lang } from './i18n';

// Numbers of the public pages, the way their reader writes them: "43 345,8" and "$544,1 млн" in
// Russian, "43,345.8" and "$544.1M" elsewhere. The terminal keeps the short trader's form
// (format.ts) in both languages, the same as on the price axis of its chart.

const NBSP = '\u00a0';

/** 5.3 -> "5,3" in Russian. */
export const comma = (text: string) => (lang === 'ru' ? text.replace('.', ',') : text);

const thousands = (text: string) => text.replaceAll(',', NBSP).replace('.', ',');

export const priceText = (v: number | null) => (lang === 'ru' ? thousands(px(v)) : px(v));

/** Signed: "+3,63%". */
export const percentText = (v: number | null, digits = 2) => comma(pct(v, digits));

const UNITS: Record<string, string> = { K: 'тыс.', M: 'млн', B: 'млрд' };

const say = (value: string, unit: string) =>
  `$${unit === 'K' ? Math.round(Number(value)) : value.replace('.', ',')}${NBSP}${UNITS[unit]}`;

/**
 * Rewrites the numbers inside a text that came with English ones: "$544.1M", "43,345.8", "0.8421".
 * A text already in the Russian form stays as it is, so running it twice changes nothing.
 */
export const ruNumbers = (text: string) =>
  text
    .replace(/\$(\d+(?:\.\d+)?)([KMB])(?![A-Za-z])/g, (_match, value: string, unit: string) => say(value, unit))
    .replace(/(?<![\d.,])\d{1,3}(?:,\d{3})+(?:\.\d+)?(?!\d|[.,]\d)/g, thousands)
    .replace(/(?<![\d.,])\d+\.\d+(?!\d|[.,]\d)/g, thousands);

/** Money the way it is said: "$640 тыс." in Russian, "$640.0K" elsewhere. */
export const money = (v: number) => localNumbers(usd(v));

/** A text of the server, left alone in the languages that write numbers as it does. */
export const localNumbers = (text: string) => (lang === 'ru' ? ruNumbers(text) : text);

/** The same for the server's HTML that is already on the page. Dates ("23.12 01:17") stay dates. */
export function speakNumbers(root: Element) {
  if (lang !== 'ru') return;
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  while (walker.nextNode()) {
    const node = walker.currentNode as Text;
    if (node.parentElement?.closest('time, a')) continue;
    const text = ruNumbers(node.data);
    if (text !== node.data) node.data = text;
  }
}
