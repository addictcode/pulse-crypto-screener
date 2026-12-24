import { boot } from './simple';
import { mountAskForm } from './ask-form';
import { coinHref } from './coin-href';
import { startSummary, STANDALONE } from './api';
import { eventRows, refreshTimes, rowHtml, type EventRow } from './event-rows';
import { isSharp } from './event-text';
import { base, tone } from './format';
import { t } from './i18n';
import { Market } from './market';
import { myCoins } from './my-coins';
import { comma, percentText, priceText } from './plain-number';
import { mountStaleBanner } from './stale';
import { load, save } from './storage';

await boot('feed');
mountAskForm();

type Filter = 'all' | 'sharp' | 'mine';

const $ = (id: string) => document.getElementById(id)!;
const market = new Market();
const list = $('fd-list');
const more = $('fd-more') as HTMLButtonElement;
const note = $('fd-note');
const coins = $('fd-coins');
const buttons = [...document.querySelectorAll<HTMLButtonElement>('[data-filter]')];

const stored = load<Filter>('feedFilter', 'all');
let filter: Filter = buttons.some((b) => b.dataset.filter === stored) ? stored : 'all';
let shown = new Set<string>();
let filled = false;
let failed = false;

function matching(): EventRow[] {
  const mine = new Set(myCoins());
  return eventRows(market, STANDALONE).filter((r) => filter === 'all' || (filter === 'sharp' ? isSharp(r.kind) : mine.has(r.symbol)));
}

function render() {
  const mine = new Set(myCoins());
  const rows = matching();
  shown = new Set(rows.map((r) => r.key));
  more.hidden = true;
  list.innerHTML = rows.map((r) => rowHtml(r, market.sparklines.get(r.symbol), coinHref(r.symbol, r.id), mine.has(r.symbol) ? t('following') : '')).join('');
  buttons.forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.filter === filter)));
  renderCoins();
  note.textContent = rows.length ? '' : emptyText(mine.size > 0);
  note.hidden = rows.length > 0;
}

function emptyText(following: boolean): string {
  if (!filled) return failed ? (STANDALONE ? t('Binance is out of reach from your network. Try again later.') : t('Pulse is not answering. It will try again by itself.')) : t('Loading events.');
  if (filter === 'mine') return following ? t('Nothing sharp has happened to your coins lately.') : t('You are not following anything yet. Open any event and follow its coin: it will appear here.');
  return STANDALONE ? t('Listening to the market. An event appears here as soon as it happens.') : t('It is quiet: nothing sharp has happened lately.');
}

/** The followed coins with their prices, so the tab is useful on a quiet day too. */
function renderCoins() {
  const symbols = filter === 'mine' ? myCoins() : [];
  coins.hidden = !symbols.length;
  coins.innerHTML = symbols
    .map((symbol) => {
      const row = market.rows.get(symbol);
      return `<li><a href="${coinHref(symbol)}"><b>${base(symbol)}</b><span>${row ? priceText(row.price) : '–'}</span><span class="${tone(row?.ch24h ?? null)}">${percentText(row?.ch24h ?? null)}</span></a></li>`;
    })
    .join('');
}

/** News waits behind a button: rows must not slide away under a finger about to tap one. */
function arrived() {
  if (!shown.size) {
    render();
    return;
  }
  const fresh = matching().filter((r) => !shown.has(r.key)).length;
  more.hidden = !fresh;
  if (fresh) more.textContent = t('Show new events: {n}', { n: fresh });
  // the lines that are already here get their little charts
  if (list.querySelector('.ev-spark:not(:has(path))') && !fresh) render();
}

buttons.forEach((button) =>
  button.addEventListener('click', () => {
    filter = button.dataset.filter as Filter;
    save('feedFilter', filter);
    render();
  }),
);
more.addEventListener('click', () => {
  render();
  window.scrollTo({ top: 0 });
  list.querySelector<HTMLElement>('a')?.focus({ preventScroll: true });
});

market.snapshot.on(() => {
  filled = true;
  renderCoins();
});
market.connectionChanged.on((state) => {
  failed = state === 'reconnecting';
  if (!filled) render();
});
market.livenessChanged.on((l) => {
  const n = l ? comma(l.times.toFixed(1)) : '';
  $('fd-live').textContent = !l ? ''
    : l.mood === 'CALM' ? t('The market is calm: ×{n} to a usual hour', { n })
    : l.mood === 'LIVELY' ? t('The market is lively: ×{n} to a usual hour', { n })
    : t('The market is as usual: ×{n} to a usual hour', { n });
});
market.newSignals.on(arrived);
market.newTape.on(arrived);
market.sparklinesUpdated.on(arrived);
setInterval(() => refreshTimes(list), 15_000);
// the coin's page may have changed the list; "back" can bring this page from the browser's cache
window.addEventListener('pageshow', (e) => {
  if (e.persisted) render();
});

render();
void startSummary(market).catch(() => {
  failed = true;
  render();
});
mountStaleBanner(market, STANDALONE, '/status/');
