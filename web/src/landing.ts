// first: listens for errors before the rest of the page runs
import './client-errors';
import '@fontsource-variable/unbounded';
import '@fontsource-variable/onest';
import './theme.css';
import './landing.css';

import { coinHref } from './coin-href';
import { eventRows, refreshTimes, rowHtml } from './event-rows';
import { base, tone } from './format';
import { localize, mountLangSwitch, t } from './i18n';
import { STANDALONE, startSummary } from './api';
import { Market } from './market';
import type { VoxelPlanet } from './planet';
import { comma, localNumbers, money, percentText, priceText } from './plain-number';
import { tapeLabel } from './tape';
import { loadTelegramTargets, mountTelegram, telegramAnchor } from './telegram';
import { mountStaleBanner } from './stale';
import { hit } from './visit';

localize();
hit('landing');
mountLangSwitch(document.getElementById('lang')!);
// sections wait out of sight only when there is a script to bring them in (see .reveal)
document.documentElement.classList.add('js');

const $ = (id: string) => document.getElementById(id)!;
const market = new Market();

// The hero planet is three.js, by far the heaviest thing on the page. It loads after the text
// and the live numbers are already on screen; without WebGL a static disc stands in for it.
let planet: VoxelPlanet | null = null;
const canvas = $('planet') as HTMLCanvasElement;
const hasWebgl = (() => {
  try {
    const probe = document.createElement('canvas');
    return Boolean(probe.getContext('webgl2') ?? probe.getContext('webgl'));
  } catch {
    return false;
  }
})();
const withoutPlanet = () => document.body.classList.add('static');
// a visitor who asked the browser to save data (Data Saver, mostly phones on mobile data) is
// spared the planet's 135 KB and gets the same still disc as a browser without WebGL
const savesData = Boolean((navigator as Navigator & { connection?: { saveData?: boolean } }).connection?.saveData);
if (hasWebgl && !savesData) {
  const tip = $('planet-tip');
  const layer = $('planet-layer');
  void import('./planet')
    .then(({ VoxelPlanet }) => {
      planet = new VoxelPlanet(canvas, {
        layer,
        onHover: (coin, x, y) => {
          if (!coin) {
            tip.hidden = true;
            return;
          }
          tip.innerHTML = `<b>${base(coin.symbol)}</b>${priceText(coin.price)} <span class="${tone(coin.ch24h)}">${percentText(coin.ch24h)}</span> <span class="mute">${money(coin.vol24h)}</span>`;
          // keep the note on the side of the pointer that has room for it
          const left = x > layer.clientWidth - 260;
          tip.style.transform = `translate3d(${x + (left ? -14 : 14)}px, ${y + 14}px, 0) translateX(${left ? '-100%' : '0'})`;
          tip.hidden = false;
        },
        onPick: (coin) => (location.href = coinHref(coin.symbol)),
      });
      refreshPlanet();
      stage();
    })
    .catch(withoutPlanet);
} else {
  withoutPlanet();
}

/**
 * The page is one shot of the planet, and scrolling directs it. Each section names what the
 * planet does while that section is on screen: the hero and the ending see only its top, lit from
 * behind like an eclipse; the demos have it beside them in daylight; for the screener it unrolls
 * into a flat field; behind the feature list it steps back and dims. A section taller than the
 * screen holds its view for as long as it fills the screen, and between sections the views are
 * blended, so the planet travels with the scroll.
 */
type View = { x: number; y: number; r: number; glow: number; flat: number; dawn: number };
const stops = [...document.querySelectorAll<HTMLElement>('[data-planet]')];
const scene = $('scene');

/** `held` runs from 0 to 1 while a tall section stays on screen. */
function viewOf(kind: string, w: number, h: number, held: number): View {
  const wide = w >= 900;
  if (kind === 'horizon' || kind === 'ending') {
    // only the top of the planet is on screen; the ending shows less of it, to leave the words alone
    const r = Math.max(0.62 * w, 0.7 * h);
    const sunk = kind === 'ending' ? 0.74 : wide ? 0.66 : 0.36;
    return { x: w / 2, y: h + r * sunk, r, glow: 1, flat: 0, dawn: 1 };
  }
  if (kind === 'field') {
    // the camera keeps closing in while the field is on screen, so the scene never stands still
    const r = (wide ? Math.min(w * 0.17, h * 0.26) : w * 0.27) * (1 + held * 0.16);
    return { x: w / 2, y: h * (wide ? 0.68 : 0.7), r, glow: 1, flat: 1, dawn: 0 };
  }
  if (kind === 'back' || !wide) return { x: w / 2, y: h / 2, r: wide ? h * 0.4 : w * 0.46, glow: wide ? 0.16 : 0.2, flat: 0, dawn: 0.5 };
  return { x: w * (kind === 'right' ? 0.74 : 0.26), y: h * 0.52, r: Math.min(h * 0.3, w * 0.2), glow: 1, flat: 0, dawn: 0 };
}

function stage() {
  const w = window.innerWidth;
  const h = window.innerHeight;
  const middle = window.scrollY + h / 2;
  // where the middle of the screen is while a section holds the view: one point for a section
  // no taller than the screen, a stretch for a taller one
  const marks = stops.map((el, i) => {
    // the hero's mark is the middle of the first screen, so the page opens exactly on its view
    if (i === 0) return { from: h / 2, to: h / 2 };
    const top = el.getBoundingClientRect().top + window.scrollY;
    const half = Math.min(h, el.offsetHeight) / 2;
    return { from: top + half, to: top + el.offsetHeight - half };
  });
  let i = 0;
  while (i < stops.length - 1 && middle >= marks[i + 1].from) i++;
  const span = marks[i].to - marks[i].from;
  const held = span > 0 ? Math.min(1, (middle - marks[i].from) / span) : 1;
  let view = viewOf(stops[i].dataset.planet!, w, h, Math.max(0, held));
  if (middle > marks[i].to && i < stops.length - 1) {
    const to = viewOf(stops[i + 1].dataset.planet!, w, h, 0);
    const raw = Math.min(1, (middle - marks[i].to) / (marks[i + 1].from - marks[i].to));
    const k = raw * raw * (3 - 2 * raw);
    const from = view;
    const mix = (key: keyof View) => from[key] + (to[key] - from[key]) * k;
    view = { x: mix('x'), y: mix('y'), r: mix('r'), glow: mix('glow'), flat: mix('flat'), dawn: mix('dawn') };
  }
  planet?.setView(view.x, view.y, view.r);
  planet?.setMood(view.flat, view.dawn);
  scene.style.opacity = view.glow.toFixed(3);
  const root = document.documentElement.style;
  // how far the first screen has been scrolled away, for the headline that parts as it leaves
  root.setProperty('--away', Math.min(1, window.scrollY / h).toFixed(4));
  root.setProperty('--page', Math.min(1, window.scrollY / Math.max(1, document.documentElement.scrollHeight - h)).toFixed(4));
}
let staged = 0;
const restage = () => {
  cancelAnimationFrame(staged);
  staged = requestAnimationFrame(stage);
};
window.addEventListener('scroll', restage, { passive: true });
window.addEventListener('resize', restage);
stage();

// each block is brought in once, the first time a fifth of it is on screen
const arrivals = new IntersectionObserver(
  (entries) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      entry.target.classList.add('in');
      arrivals.unobserve(entry.target);
    }
  },
  { threshold: 0.2 },
);
document.querySelectorAll('.reveal').forEach((el) => arrivals.observe(el));

// what the tape reports also happens on the planet, a few events at a time so it stays readable
market.newTape.on((items) => {
  items.slice(0, 3).forEach((item) => {
    const { label, value, tone: mood } = tapeLabel(item);
    planet?.pulse(item.symbol, `<b>${base(item.symbol)}</b>${label} <span class="${mood}">${localNumbers(value)}</span>`, mood);
  });
});

const refreshPlanet = () => planet?.setCoins([...market.rows.values()]);
market.snapshot.on(refreshPlanet);
setInterval(refreshPlanet, 5_000);

/** The strip under the hero: the most traded pairs, running. Built once, then only numbers change. */
const tickerCells = new Map<string, HTMLElement[]>();
let tickerShown = new Map<string, string>();
function renderTicker() {
  const track = $('ticker-track');
  if (!tickerCells.size) {
    const top = [...market.rows.values()].sort((a, b) => b.vol24h - a.vol24h).slice(0, 24);
    if (!top.length) return;
    const item = (symbol: string) =>
      `<a href="${coinHref(symbol)}" data-sym="${symbol}"><b>${base(symbol)}</b><span class="p"></span><span class="c"></span></a>`;
    // a short market is repeated until one run is wider than any screen
    const run = top.map((r) => item(r.symbol)).join('').repeat(Math.ceil(24 / top.length));
    // two runs in a row: the track slides by exactly one of them and starts over unseen
    track.innerHTML = `<div>${run}</div><div aria-hidden="true">${run.replaceAll('<a ', '<a tabindex="-1" ')}</div>`;
    track.querySelectorAll<HTMLElement>('a').forEach((a) => {
      const cells = tickerCells.get(a.dataset.sym!) ?? [];
      cells.push(a);
      tickerCells.set(a.dataset.sym!, cells);
    });
    $('ticker').classList.add('on');
  }
  const shown = new Map<string, string>();
  for (const [symbol, cells] of tickerCells) {
    const row = market.rows.get(symbol);
    if (!row) continue;
    const price = priceText(row.price);
    const change = percentText(row.ch24h);
    shown.set(symbol, price + change);
    if (tickerShown.get(symbol) === price + change) continue;
    for (const cell of cells) {
      cell.querySelector('.p')!.textContent = price;
      const mark = cell.querySelector<HTMLElement>('.c')!;
      mark.textContent = change;
      mark.className = `c ${tone(row.ch24h)}`;
    }
  }
  tickerShown = shown;
}
market.snapshot.on(renderTicker);
setInterval(renderTicker, 2_000);

function renderStats() {
  $('s-pairs').textContent = market.rows.size ? String(market.rows.size) : '–';
  const since = Date.now() - 5 * 60_000;
  const liquidated = market.liquidations.filter((l) => l.time >= since).reduce((sum, l) => sum + l.price * l.quantity, 0);
  // nothing heard yet is not "nobody was liquidated"
  $('s-liq').textContent = market.receivedAt ? money(liquidated) : '–';
}
function renderLiveness() {
  const l = market.liveness;
  $('s-live').textContent = l ? `${{ CALM: t('calm'), USUAL: t('usual'), LIVELY: t('lively') }[l.mood]} ×${comma(l.times.toFixed(1))}` : '–';
}
market.livenessChanged.on(renderLiveness);
setInterval(renderStats, 1_000);
market.snapshot.on(renderStats);

/** The feed's own lines (feed-page.ts), the latest few. */
const PREVIEW = 5;

function renderFeed() {
  const rows = eventRows(market, STANDALONE).slice(0, PREVIEW);
  if (!rows.length) {
    if (market.rows.size) $('feed-preview').innerHTML = `<li class="empty-note">${t('It is quiet: nothing sharp has happened lately.')}</li>`;
    return;
  }
  $('feed-preview').innerHTML = rows.map((r) => rowHtml(r, market.sparklines.get(r.symbol), coinHref(r.symbol, r.id))).join('');
}
market.snapshot.on(renderFeed);
market.newSignals.on(renderFeed);
market.newTape.on(renderFeed);
market.sparklinesUpdated.on(renderFeed);
setInterval(() => refreshTimes($('feed-preview')), 15_000);

function renderMovers() {
  const movers = [...market.rows.values()]
    .filter((r) => r.ch5m !== null && r.vol24h > 20_000_000)
    .sort((a, b) => Math.abs(b.ch5m!) - Math.abs(a.ch5m!))
    .slice(0, 5);
  if (!movers.length) return;
  ($('movers-preview') as HTMLTableElement).tBodies[0].innerHTML = movers
    .map(
      (r) => `<tr><td>${base(r.symbol)}</td><td class="r">${priceText(r.price)}</td><td class="r ${tone(r.ch5m)}">${percentText(r.ch5m)} ${t('5m')}</td><td class="r mute">${money(r.vol24h)}</td></tr>`,
    )
    .join('');
}
market.snapshot.on(renderMovers);
setInterval(renderMovers, 3_000);

/**
 * Telegram on the first screen takes the place of "See it live" at exactly its width, with a
 * short label, so nothing on the screen moves or wraps when it arrives (on a phone a longer button
 * would push the row onto two lines; the layout-shift budget in e2e watches this). The bot comes
 * first; the channel shows there only when there is no bot. The ending has room for both.
 */
// measured once the web font is in, or the width would be that of the fallback font
void Promise.all([loadTelegramTargets(), document.fonts.ready]).then(([[first]]) => {
  if (!first) return;
  const live = $('hero-live');
  const button = telegramAnchor(first, 'ghost tg-fit', 'Telegram');
  button.setAttribute('aria-label', first.label);
  button.style.width = `${live.getBoundingClientRect().width}px`;
  live.replaceWith(button);
});
void mountTelegram($('final-tg'), 'ghost');
void mountTelegram($('tg-row'), 'ghost');

// a poll of the summary, not the stream: the landing needs a fraction of it (see startSummary)
void startSummary(market).catch(() => undefined);
// the numbers stopped: the page says so instead of looking like a calm market
mountStaleBanner(market, STANDALONE, '/status/');
