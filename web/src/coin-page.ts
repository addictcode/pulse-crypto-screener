import { boot, otherLanguage, serverPart, whileVisible } from './simple';
import { candles, coin, explain, siteLinks, startSummary, STANDALONE } from './api';
import { askHref, mountAskForm } from './ask-form';
import { candleChart } from './candle-svg';
import { eventRows, phraseHtml, refreshTimes, type EventRow } from './event-rows';
import { signalWords, since } from './event-text';
import { tone } from './format';
import { meaning } from './glossary';
import { hourAfterText } from './hour-after';
import { lang, t } from './i18n';
import { Market } from './market';
import { myCoins, toggleMine } from './my-coins';
import { comma, percentText, priceText, speakNumbers } from './plain-number';
import { mountStaleBanner } from './stale';
import { hit } from './visit';

await boot('coin');

const FRAMES = {
  hour: { interval: '1m', count: 60, seconds: 3_600 },
  day: { interval: '15m', count: 96, seconds: 86_400 },
  week: { interval: '4h', count: 42, seconds: 7 * 86_400 },
} as const;
type Frame = keyof typeof FRAMES;

const $ = (id: string) => document.getElementById(id)!;
const market = new Market();

function named(): string {
  const raw = /\/coin\/([^/]+)\/?$/.exec(location.pathname)?.[1] ?? new URLSearchParams(location.search).get('s') ?? '';
  try {
    return decodeURIComponent(raw).toUpperCase();
  } catch {
    return '';
  }
}
const name = named();
const symbol = `${name}USDT`;
/** The event the visitor tapped in the feed; without one, the latest. */
const wanted = Number(/^#e(\d+)$/.exec(location.hash)?.[1] ?? NaN);

let event: EventRow | null = null;
/** The key of the event on screen; "" is "no event", undefined is "not asked yet". */
let told: string | undefined;
let frame: Frame | null = null;
let picked = false;
let explained = '';
let drawn = 0;

// ---------- the name and the price ----------

const hero = $('co-hero');

function showPrice(price: number, day: number | null) {
  $('co-price').textContent = priceText(price);
  $('co-day').innerHTML = `<span class="${tone(day, 0)}">${percentText(day)}</span>`;
}

async function fillFromServer() {
  if (STANDALONE) return;
  const [top, body] = await Promise.all([serverPart(`coin/${encodeURIComponent(name)}`, 'hero'), serverPart(`coin/${encodeURIComponent(name)}`, 'body')]);
  hero.innerHTML = top;
  $('co-body').innerHTML = body;
  speakNumbers(hero);
  speakNumbers($('co-body'));
}

function ownHero() {
  hero.innerHTML = '<h1></h1><p class="co-price"><b id="co-price">–</b> <span id="co-day"></span> <small></small></p>';
  hero.querySelector('h1')!.textContent = name;
  hero.querySelector('small')!.textContent = t('in 24 hours');
  document.title = `${name} | Pulse`;
}

// ---------- the event ----------

function showEvent(next: EventRow | null) {
  const key = next?.key ?? '';
  if (key === told) return;
  told = key;
  event = next;
  const line = $('co-event');
  $('co-why').hidden = !event;
  if (!event) {
    line.textContent = t('Nothing sharp has happened to it lately.');
  } else {
    line.innerHTML = `${phraseHtml(event.words)} <time data-time="${event.time}">${since(event.time)}</time>`;
    const hour = hourAfterText(event.kind, event.id !== null, comma);
    $('co-hour').textContent = hour;
    $('co-hour').hidden = !hour;
    void showExplanation(event);
  }
  if (!picked) frame = frameOf(event);
  void draw();
}

function frameOf(e: EventRow | null): Frame {
  const age = e ? (Date.now() - e.time) / 1000 : Infinity;
  return age < 50 * 60 ? 'hour' : age < FRAMES.day.seconds * 0.95 || !e ? 'day' : 'week';
}

async function showExplanation(e: EventRow) {
  if (explained === e.key) return;
  explained = e.key;
  const text = $('co-explain');
  const by = $('co-by');
  by.hidden = true;
  if (e.id === null) {
    text.textContent = meaning(e.kind);
    return;
  }
  text.textContent = t('Putting it into words.');
  try {
    const answer = await explain(e.id);
    if (explained !== e.key) return;
    text.textContent = lang === 'ru' ? answer.ru : answer.en;
    by.hidden = !answer.ai;
  } catch {
    if (explained === e.key) text.textContent = meaning(e.kind);
  }
}

// ---------- the chart ----------

async function draw() {
  const current = frame ?? 'day';
  const { interval, count } = FRAMES[current];
  document.querySelectorAll<HTMLButtonElement>('[data-frame]').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.frame === current)));
  const turn = ++drawn;
  try {
    const data = await candles(symbol, interval, count);
    if (turn !== drawn) return;
    // the event is told when it is over: its five (open interest: fifteen) minutes are behind it
    const minutes = event && /^(OPEN_INTEREST|OI_)/.test(event.kind) ? 15 : event?.kind.endsWith('_1M') ? 1 : 5;
    const chart = candleChart(data, event ? { from: event.time / 1000 - minutes * 60, to: event.time / 1000 + 1 } : null);
    const box = $('co-chart');
    if (!chart) {
      box.innerHTML = '';
      $('co-chart-note').textContent = t('There is no chart for this period yet.');
      return;
    }
    box.innerHTML = `${chart.svg}<span class="co-hi">${priceText(chart.high)}</span><span class="co-lo">${priceText(chart.low)}</span>`;
    box.setAttribute('aria-label', t('{coin} price: from {low} to {high} in the period', { coin: name, low: priceText(chart.low), high: priceText(chart.high) }));
    $('co-chart-note').textContent = chart.marked ? t('The light band is the moment of the event') : '';
  } catch {
    if (turn === drawn && !$('co-chart').firstChild) $('co-chart-note').textContent = t('The chart did not load. It will try again by itself.');
  }
}

document.querySelectorAll<HTMLButtonElement>('[data-frame]').forEach((b) =>
  b.addEventListener('click', () => {
    frame = b.dataset.frame as Frame;
    picked = true;
    void draw();
  }),
);

// ---------- follow ----------

let bot = '';

function showFollow() {
  const on = myCoins().includes(symbol);
  const button = $('co-follow') as HTMLButtonElement;
  button.setAttribute('aria-pressed', String(on));
  button.textContent = on ? t('Following {coin}', { coin: name }) : bot ? t('Follow in Telegram') : t('Add to my coins');
  $('co-follow-note').textContent = on
    ? bot
      ? t('Press again to take it off this site. In the bot: /unwatch {coin}', { coin: name })
      : t('It is in the feed, under “My coins”. Press again to remove it.')
    : bot
      ? t('The bot writes when something happens to {coin} again', { coin: name })
      : t('Its events will be in the feed under “My coins”');
}

$('co-follow').addEventListener('click', () => {
  const on = toggleMine(symbol, t('Watchlist'));
  if (on && bot) {
    hit('bot-click');
    // Telegram takes only Latin letters, digits, "-" and "_" in a start link
    const start = /^[A-Za-z0-9_-]{1,58}$/.test(name) ? `coin-${name}` : 'site';
    window.open(`https://t.me/${encodeURIComponent(bot)}?start=${start}`, '_blank', 'noopener');
  }
  showFollow();
});

function missing() {
  $('co-live').hidden = true;
  hero.innerHTML = `<h1></h1><p class="si-lede"></p>`;
  hero.querySelector('h1')!.textContent = t('No such coin');
  hero.querySelector('p')!.textContent = t('There is no such pair among the USDT futures of Binance.');
}

// ---------- start ----------

if (!name) {
  missing();
} else {
  if (!hero.querySelector('h1')) ownHero();
  speakNumbers(hero);
  speakNumbers($('co-body'));
  // the page came in the other language, or without the server's part (the dev server)
  if (otherLanguage() || !$('co-body').firstElementChild) void fillFromServer().catch(() => undefined);
  showFollow();
  if (!STANDALONE) {
    mountAskForm(symbol);
    for (const q of [t('Will {coin} go up?', { coin: name }), t('Large orders in {coin}', { coin: name }), t('Tell me when {coin} falls 5%', { coin: name })]) {
      const chip = document.createElement('a');
      chip.href = askHref(q, symbol);
      chip.textContent = q;
      $('co-chips').append(chip);
    }
  }
  ($('co-terminal') as HTMLAnchorElement).hash = `screener:${symbol}`;
  void siteLinks()
    .then((links) => {
      bot = links.bot;
      showFollow();
      if (!links.partner?.name) return;
      const partner = $('co-partner');
      const a = partner.querySelector('a')!;
      a.href = links.partner.url.replaceAll('{base}', encodeURIComponent(name));
      a.textContent = t('Open {coin} on {exchange}', { coin: name, exchange: links.partner.name });
      partner.hidden = false;
    })
    .catch(() => undefined);

  if (STANDALONE) {
    const update = () => {
      const row = market.rows.get(symbol);
      if (row) showPrice(row.price, row.ch24h);
      showEvent(eventRows(market, true).find((r) => r.symbol === symbol) ?? null);
    };
    market.snapshot.on(() => (market.rows.has(symbol) ? update() : missing()));
    market.delta.on(update);
    market.newTape.on(update);
    void startSummary(market).catch(() => ($('co-event').textContent = t('Binance is out of reach from your network. Try again later.')));
    void draw();
  } else {
    let latest: number | undefined;
    whileVisible(5_000, () =>
      void coin(symbol)
        .then((answer) => {
          market.receivedAt = Date.now();
          market.setFeedAge(answer.feedAge);
          showPrice(answer.row.price, answer.row.ch24h);
          const signals = answer.signals;
          const chosen = signals.find((s) => s.id === wanted) ?? signals[0];
          showEvent(chosen ? { key: `s${chosen.id}`, time: chosen.time, symbol, kind: chosen.type, words: signalWords(chosen), id: chosen.id } : null);
          // a new event: the server's list below has it too
          if (latest !== undefined && latest !== signals[0]?.id) void fillFromServer().then(() => showPrice(answer.row.price, answer.row.ch24h)).catch(() => undefined);
          latest = signals[0]?.id ?? 0;
        })
        .catch((e: Error) => {
          if (e.message === 'HTTP 404') missing();
          else if (told === undefined) $('co-event').textContent = t('Pulse is not answering. It will try again by itself.');
        }),
    );
  }
  setInterval(() => {
    if (!document.hidden) void draw();
    refreshTimes($('co-live'));
  }, 30_000);
  mountStaleBanner(market, STANDALONE, '/status/');
}

// links back keep the language of the page; the feed remembers its own filter
($('co-back') as HTMLAnchorElement).addEventListener('click', (e) => {
  // came from the feed: "back" returns to the same place in it
  if (document.referrer && new URL(document.referrer).origin === location.origin && /\/feed\/$/.test(new URL(document.referrer).pathname) && history.length > 1) {
    e.preventDefault();
    history.back();
  }
});
