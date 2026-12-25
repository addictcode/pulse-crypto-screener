// first: listens for errors before the rest of the page runs
import './client-errors';
import '@fontsource-variable/unbounded';
import '@fontsource-variable/onest';
import './theme.css';
import './landing.css';
import './play.css';

import { duration } from './ago';
import { lang, localize, mountLangSwitch, t } from './i18n';
import { percentText } from './plain-number';
import { drawFrame } from './play-chart';
import {
  ROUNDS, answerOf, coinToss, dailyNumber, dayOf, finish, nextPack, playedDaily, priceRange, score, storeDaily, storeSeries, storedDaily, storedPlayed, storedSeries, storedTotals, streakOn, untilNextDay, verdict,
  type DailyStock, type Pick, type Round, type Series,
} from './play-game';
import { loadTelegramTargets, telegramAnchor } from './telegram';
import { hit } from './visit';

localize();
hit('play');
mountLangSwitch(document.getElementById('lang')!);

const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;
const canvas = $<HTMLCanvasElement>('pl-canvas');
const calm = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
/** How long the hour after the question takes to play. */
const PLAY_MS = 2_400;

let rounds: Round[] = [];
let series: Series | null = storedSeries();
/** the round of the day while it is on screen, and the day it belongs to */
let daily: { round: Round; day: number } | null = null;
/** the frame on screen, redrawn when the window changes size */
let frame: (() => void) | null = null;

/**
 * Where the rounds are: the folder of the English page. The Russian twin (/ru/play/) is one folder
 * down and fetches them from there; relative, so it also works on GitHub Pages under a sub-path.
 */
const ROUNDS_DIR = document.documentElement.dataset.pageLang === 'ru' ? '../../play/' : '';

/** Rounds of one pack. */
async function loadPack(pack: number): Promise<Round[]> {
  const response = await fetch(`${ROUNDS_DIR}rounds-${String(pack).padStart(2, '0')}.json`);
  if (!response.ok) throw new Error(`pack ${pack}: ${response.status}`);
  return (await response.json()) as Round[];
}

async function packCount(): Promise<number> {
  const response = await fetch(`${ROUNDS_DIR}index.json`);
  return response.ok ? ((await response.json()) as { packs: number }).packs : 1;
}

function show(section: 'intro' | 'round' | 'done') {
  $('pl-intro').hidden = section !== 'intro';
  $('pl-round').hidden = section !== 'round';
  $('pl-done').hidden = section !== 'done';
}

function history() {
  const totals = storedTotals();
  const el = $('pl-history');
  if (!totals.games) return;
  el.textContent = t('Played so far: {games} games, you guessed {you} of {rounds}, the coin {coin}.', { ...totals });
  el.hidden = false;
}

const day = (iso: string) =>
  new Date(`${iso}T12:00:00Z`).toLocaleDateString({ ru: 'ru-RU', es: 'es-ES', tr: 'tr-TR', en: 'en-GB' }[lang], { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });

function scoreLine() {
  if (!series) return;
  const { you, coin } = score(rounds, series);
  $('pl-score').textContent = t('You {you} · coin {coin}', { you, coin });
}

/** The question: the chart up to the signal candle, on a scale that knows only those candles. */
function ask() {
  const i = series?.picks.length ?? 0;
  const r = daily?.round ?? rounds[i];
  if (!r) return;
  if (daily) {
    $('pl-step').textContent = t('Round of the day');
    $('pl-score').textContent = streakLine();
  } else {
    $('pl-step').textContent = t('Round {n} of {total}', { n: i + 1, total: ROUNDS });
    scoreLine();
  }
  $('pl-ask').hidden = false;
  $('pl-after').hidden = true;
  const slots = r.candles.length;
  frame = () => drawFrame(canvas, { candles: r.candles, shown: r.at + 1, range: priceRange(r.candles, r.at + 1), at: r.at, slots });
  frame();
}

/** The answer: the real next hour plays, the scale opens up to it, then the coin is named. */
function answer(pick: Pick) {
  const i = series?.picks.length ?? 0;
  const r = daily?.round ?? rounds[i];
  if (!r) return;
  const right = pick === answerOf(r);
  const coin = coinToss(Math.random);
  if (daily) {
    // kept at once: a reload must not give a second try
    storeDaily(playedDaily(storedDaily(), daily.day, right));
    $('pl-score').textContent = streakLine();
  } else if (series) {
    series.picks.push(pick);
    series.coins.push(coin);
    storeSeries(series);
    scoreLine();
  }

  $('pl-ask').hidden = true;
  $('pl-after').hidden = false;
  $('pl-verdict').textContent = `${right ? t('Right.') : t('Not this time.')} ${t('An hour later: {move}', { move: percentText(r.hour) })}`;
  $('pl-verdict').dataset.tone = right ? 'up' : 'down';
  $('pl-reveal').textContent = t('It was {coin}, {day}: a {kind} of {move} in five minutes. The coin said {side}.', {
    coin: r.coin,
    day: day(r.day),
    kind: r.type === 'PUMP' ? t('pump') : t('dump'),
    // five minutes as the signal counts them: from the open four candles back to the signal close
    move: percentText(Math.abs((r.candles[r.at][3] / r.candles[r.at - 4][0] - 1) * 100), 1).replace(/^[+−-]/, ''),
    side: coin === 'up' ? t('higher') : t('lower'),
  });
  $('pl-next').textContent = daily || i + 1 === ROUNDS ? t('See the result') : t('Next round');

  const start = performance.now();
  const from = priceRange(r.candles, r.at + 1);
  const to = priceRange(r.candles, r.candles.length);
  const slots = r.candles.length;
  const step = (now: number) => {
    const k = calm ? 1 : Math.min(1, (now - start) / PLAY_MS);
    const ease = 1 - (1 - k) ** 3;
    const shown = r.at + 1 + Math.round((r.candles.length - r.at - 1) * k);
    const range: [number, number] = [from[0] + (to[0] - from[0]) * ease, from[1] + (to[1] - from[1]) * ease];
    frame = () => drawFrame(canvas, { candles: r.candles, shown, range, at: r.at, slots });
    frame();
    if (k < 1) requestAnimationFrame(step);
  };
  requestAnimationFrame(step);
}

/** "3 days in a row", and nothing before there is a row. */
function streakLine(): string {
  const days = streakOn(storedDaily(), dayOf(Date.now()));
  return days > 1 ? t('Days in a row: {n}', { n: days }) : '';
}

/** What the intro says about today: the round waits, or how it went and when the next one comes. */
function today() {
  const now = Date.now();
  const state = storedDaily();
  const done = state?.day === dayOf(now);
  $<HTMLButtonElement>('pl-daily').hidden = done;
  $('pl-start').className = done ? 'cta' : 'ghost';
  if (!done && !streakLine()) return;
  $('pl-today').textContent = [
    done ? (state!.right ? t('Today you guessed right.') : t('Today you did not guess.')) : t('One chart a day, the same for everyone.'),
    streakLine() && `${streakLine()}.`,
    done ? t('The next round of the day in {time}.', { time: duration(untilNextDay(now)) }) : '',
  ].filter(Boolean).join(' ');
}

async function startDaily() {
  const day = dayOf(Date.now());
  // midnight passed, or another tab has played it: the intro says so
  if (storedDaily()?.day === day) return today();
  try {
    const stock = (await (await fetch(`${ROUNDS_DIR}daily/index.json`)).json()) as DailyStock;
    const response = await fetch(`${ROUNDS_DIR}daily/${String(dailyNumber(stock, day)).padStart(3, '0')}.json`);
    if (!response.ok) throw new Error(`daily: ${response.status}`);
    daily = { round: (await response.json()) as Round, day };
  } catch {
    $('pl-today').textContent = t('The round of the day did not load. Try again in a minute.');
    return;
  }
  show('round');
  ask();
}

async function start() {
  daily = null;
  const played = storedPlayed();
  const pack = nextPack(await packCount(), played);
  series = { pack, picks: [], coins: [] };
  storeSeries(series);
  rounds = await loadPack(pack);
  show('round');
  ask();
}

/** The end of a game or of the day's round: the result, the card, and one thing to do next. */
function ended(title: string, word: string, big: string, small: string) {
  hit('play-done');
  $('pl-total').textContent = title;
  $('pl-word').textContent = word;
  show('done');
  void card(big, small);
  void loadTelegramTargets().then((targets) => {
    const bot = targets.find((target) => target.kind === 'bot');
    if (bot) $('pl-act').replaceWith(Object.assign(telegramAnchor(bot, 'cta', t('Follow the market in the bot')), { id: 'pl-act' }));
  });
}

function dailyDone() {
  const state = storedDaily();
  daily = null;
  if (!state) return;
  $('pl-again').textContent = t('Play ten rounds');
  ended(
    state.right ? t('Today you guessed right.') : t('Today you did not guess.'),
    `${t('Rounds of the day: {played}, guessed: {guessed}.', { played: state.played, guessed: state.guessed })} ${t('The next round of the day in {time}.', { time: duration(untilNextDay(Date.now())) })}`,
    state.right ? t('Guessed') : t('Missed'),
    streakLine() || t('Round of the day'),
  );
}

function done() {
  if (!series) return;
  const { you, coin } = score(rounds, series);
  finish(series.pack, you, coin);
  series = null;
  $('pl-again').textContent = t('Play again');
  ended(t('You guessed {you} of {total}. The coin: {coin}.', { you, total: ROUNDS, coin }), t(verdict(you, coin)), `${you}/${ROUNDS}`, t('the coin: {coin}/{total}', { coin, total: ROUNDS }));
}

/** The address a shared result leads to, tagged so the funnel knows where its visitors came from. */
const shareUrl = () => `${location.origin}${location.pathname}?utm_source=game`;

let cardBlob: Blob | null = null;

/** The result as a picture: for a story or a chat, the same dark look as the site. */
async function card(big: string, small: string) {
  await document.fonts.ready;
  const c = document.createElement('canvas');
  c.width = 1080;
  c.height = 1350;
  const ctx = c.getContext('2d')!;
  ctx.fillStyle = '#040405';
  ctx.fillRect(0, 0, c.width, c.height);
  ctx.fillStyle = '#e8e9ec';
  ctx.textAlign = 'center';
  ctx.font = '600 48px "Onest Variable", sans-serif';
  ctx.fillText('Pulse', 540, 150);
  ctx.font = '800 64px "Unbounded Variable", sans-serif';
  ctx.fillText(t("Guess what's next").toUpperCase(), 540, 330, 960);
  // a score fills the card; a word is too wide for that
  const score = big.includes('/');
  ctx.font = `800 ${score ? 300 : 130}px "Unbounded Variable", sans-serif`;
  ctx.fillText(big, 540, score ? 720 : 660, 960);
  ctx.fillStyle = '#a0a3aa';
  ctx.font = '500 52px "Onest Variable", sans-serif';
  ctx.fillText(small, 540, 830, 960);
  ctx.font = '500 38px "Onest Variable", sans-serif';
  ctx.fillText(t('Real Binance charts. Can you beat a coin?'), 540, 1050, 960);
  ctx.fillStyle = '#777a82';
  ctx.font = '500 32px "Onest Variable", sans-serif';
  ctx.fillText(`${location.host}${location.pathname}`, 540, 1230, 960);
  cardBlob = await new Promise<Blob | null>((resolve) => c.toBlob(resolve, 'image/png'));
  if (cardBlob) $<HTMLImageElement>('pl-card').src = URL.createObjectURL(cardBlob);
}

async function share() {
  const text = $('pl-total').textContent ?? '';
  const file = cardBlob ? new File([cardBlob], 'pulse-guess.png', { type: 'image/png' }) : null;
  try {
    if (file && navigator.canShare?.({ files: [file] })) {
      await navigator.share({ files: [file], text: `${text} ${shareUrl()}` });
      return;
    }
    if (navigator.share) {
      await navigator.share({ text, url: shareUrl() });
      return;
    }
  } catch {
    // the share sheet was closed: nothing to do
    return;
  }
  // no share sheet (most computers): save the picture and copy the link
  if (cardBlob) {
    const link = document.createElement('a');
    link.href = URL.createObjectURL(cardBlob);
    link.download = 'pulse-guess.png';
    link.click();
  }
  void navigator.clipboard?.writeText(shareUrl()).catch(() => {});
  $('pl-share').textContent = t('Picture saved, link copied');
}

document.querySelectorAll<HTMLButtonElement>('[data-pick]').forEach((b) => b.addEventListener('click', () => answer(b.dataset.pick as Pick)));
$('pl-next').addEventListener('click', () => (daily ? dailyDone() : series && series.picks.length < ROUNDS ? ask() : done()));
$('pl-daily').addEventListener('click', () => void startDaily());
$('pl-start').addEventListener('click', () => void start());
$('pl-again').addEventListener('click', () => void start());
$('pl-share').addEventListener('click', () => void share());
new ResizeObserver(() => frame?.()).observe(canvas);

// a series left halfway continues where it stopped
async function resume() {
  history();
  today();
  if (!series) return;
  try {
    rounds = await loadPack(series.pack);
  } catch {
    series = null;
    storeSeries(null);
    return;
  }
  show('round');
  if (series.picks.length >= ROUNDS) done();
  else ask();
}
void resume();
