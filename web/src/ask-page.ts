import { boot } from './simple';
import './ask-form.css';
import './ask-page.css';
import { ask, candles, siteLinks, signalHistory } from './api';
import { candleChart } from './candle-svg';
import { coinHref } from './coin-href';
import { escapeHtml } from './event-rows';
import { signalWords, since } from './event-text';
import { base } from './format';
import { lang, t } from './i18n';
import { localNumbers, percentText, priceText } from './plain-number';
import type { Answer, Signal, SiteLinks } from './types';
import { hit } from './visit';

await boot('ask');

const $ = (id: string) => document.getElementById(id)!;
const talk = $('as-talk');
const input = $('as-q') as HTMLInputElement;

/** The pair the talk is about: "why?" after "what's up with INIT?" is about INIT. */
let about: string | null = null;
let turns = 0;
let links: SiteLinks = { bot: '', channel: '' };

// ---------- the parts of an answer ----------

const paragraphs = (text: string[]) => text.map((p) => `<p class="as-in">${escapeHtml(localNumbers(p))}</p>`).join('');

function byline(a: Answer): string {
  const left = a.left === null ? '' : ` ${t('AI answers left today: {n}.', { n: a.left })}`;
  if (a.ai) return escapeHtml(t('Worded by AI from the numbers below. The numbers are checked, the wording may be off.') + left);
  if (a.left !== 0) return '';
  const more = links.premium ? ` <a href="${escapeHtml(new URL('../premium/', location.href).pathname)}">${escapeHtml(t('More in premium'))}</a>` : '';
  return escapeHtml(t('AI answers for today are used up, so this one is written by rules.')) + more;
}

function figures(a: Answer): string {
  if (!a.figures.length) return '';
  return `<dl class="as-figures">${a.figures
    .map((f) => `<div><dt>${escapeHtml(f.label)}</dt><dd class="${f.tone}">${escapeHtml(localNumbers(f.value))}${f.note ? `<small>${escapeHtml(localNumbers(f.note))}</small>` : ''}</dd></div>`)
    .join('')}</dl>`;
}

/** A hundred dots for a hundred such events: easier to feel than "44%". */
function odds(a: Answer): string {
  if (!a.odds) return '';
  const { kind, same, events } = a.odds;
  const [first, second] = kind === 'PUMP' ? ['up', 'down'] : kind === 'DUMP' ? ['down', 'up'] : ['one', ''];
  const title =
    kind === 'PUMP' ? t('100 sharp rises, an hour later') : kind === 'DUMP' ? t('100 sharp falls, an hour later') : t('100 bursts of trading, an hour later');
  const count = events.toLocaleString(lang === 'ru' ? 'ru-RU' : 'en-US');
  return (
    `<section class="as-odds"><h3>${escapeHtml(title)}</h3><div class="as-dots" aria-hidden="true">` +
    Array.from({ length: 100 }, (_, i) => `<i class="${i < same ? first : second}" style="--i:${i}"></i>`).join('') +
    `</div><p class="as-key"><span><i class="${first}"></i><b>${same}</b> ${escapeHtml(t('went on the same way'))}</span><span><i class="${second}"></i><b>${100 - same}</b> ${escapeHtml(t('did not'))}</span></p>` +
    `<p>${escapeHtml(t('From {n} real events on Binance futures, August to October 2026, with none left out.', { n: count }))}</p></section>`
  );
}

function past(a: Answer): string {
  if (!a.past.length) return '';
  return (
    `<section class="as-past"><h3>${escapeHtml(t('The last events of {coin} and the hour after', { coin: base(a.symbol ?? '') }))}</h3><ol>` +
    a.past.map((s) => `<li><span>${escapeHtml(shortly(s))} <time>${since(s.time)}</time></span><span class="${(s.ret1h ?? 0) > 0 ? 'up' : (s.ret1h ?? 0) < 0 ? 'down' : ''}">${percentText(s.ret1h)}</span></li>`).join('') +
    '</ol></section>'
  );
}

function shortly(s: Signal): string {
  const w = signalWords(s);
  const text = `${w.before}${w.value}${w.after}`.replace(/^: /, '');
  return `${text.charAt(0).toUpperCase()}${text.slice(1)},`;
}

const coins = (a: Answer) =>
  a.coins.length
    ? `<ul class="as-coins">${a.coins
        .map((c) => `<li><button type="button" data-ask="${escapeHtml(t("What's up with {coin}?", { coin: base(c.symbol) }))}" data-about="${escapeHtml(c.symbol)}"><b>${escapeHtml(base(c.symbol))}</b><span>${escapeHtml(localNumbers(c.price))}</span><span class="${c.tone}">${escapeHtml(c.change)}</span></button></li>`)
        .join('')}</ul>`
    : '';

function alertButton(a: Answer): string {
  if (!a.alert) return '';
  if (!links.bot) return `<p class="as-by">${escapeHtml(t('Alerts are sent by the Telegram bot of Pulse, and it is not open yet.'))}</p>`;
  const start = a.alert.start ?? 'site';
  return `<a class="si-btn" id="as-alert" target="_blank" rel="noopener" href="https://t.me/${encodeURIComponent(links.bot)}?start=${encodeURIComponent(start)}">${escapeHtml(t('Set it in Telegram'))}</a>`;
}

const chips = (questions: string[]) => `<div class="ask-chips">${questions.map((q) => `<button type="button" data-ask="${escapeHtml(q)}">${escapeHtml(q)}</button>`).join('')}</div>`;

const WAIT = '<div class="as-wait" aria-hidden="true"><i></i><i></i><i></i></div>';

// ---------- the chart ----------

async function chart(box: HTMLElement, a: Answer) {
  const event = a.event;
  const recent = event !== null && Date.now() - event.time < 50 * 60_000;
  const minutes = event?.type === 'OPEN_INTEREST' ? 15 : 5;
  try {
    const data = recent ? await candles(a.symbol!, '1m', 60) : await candles(a.symbol!, '15m', 96);
    const drawn = candleChart(data, event ? { from: event.time / 1000 - minutes * 60, to: event.time / 1000 + 1 } : null);
    if (!drawn) return box.remove();
    const name = base(a.symbol!);
    box.innerHTML =
      `<div class="co-chart as-in" role="img" aria-label="${escapeHtml(t('{coin} price: from {low} to {high} in the period', { coin: name, low: priceText(drawn.low), high: priceText(drawn.high) }))}">${drawn.svg}<span class="co-hi">${priceText(drawn.high)}</span><span class="co-lo">${priceText(drawn.low)}</span></div>` +
      `<small>${escapeHtml(recent ? t('The last hour.') : t('The last 24 hours.'))}${drawn.marked ? ` ${escapeHtml(t('The light band is the moment of the event'))}` : ''}</small>`;
  } catch {
    box.remove();
  }
}

// ---------- the talk ----------

async function put(question: string, symbol: string | null = about) {
  const q = question.trim();
  if (!q) return;
  const turn = ++turns;
  document.body.classList.add('talking');
  history.replaceState(null, '', `#q=${encodeURIComponent(q)}${symbol ? `&c=${encodeURIComponent(symbol)}` : ''}`);
  talk.insertAdjacentHTML('beforeend', `<article class="as-turn"><p class="as-q">${escapeHtml(q)}</p><div class="as-answer">${WAIT}</div></article>`);
  const article = talk.lastElementChild as HTMLElement;
  const body = article.querySelector<HTMLElement>('.as-answer')!;
  article.scrollIntoView({ block: 'start', behavior: turns > 1 && !matchMedia('(prefers-reduced-motion: reduce)').matches ? 'smooth' : 'auto' });
  input.value = '';
  try {
    const first = await ask(q, symbol, lang, false);
    about = first.symbol ?? about;
    if (turn === turns) input.placeholder = about ? t('Ask more about {coin}', { coin: base(about) }) : input.placeholder;
    show(body, first);
    if (!first.canAi) return;
    // the numbers are on screen already; only the words wait for the model
    let worded = first;
    try {
      worded = await ask(q, symbol, lang, true);
    } catch {
      // the rules' words are as good an answer
    }
    body.querySelector('.as-text')!.innerHTML = paragraphs(worded.text);
    body.querySelector('.as-by')!.innerHTML = byline(worded);
  } catch (e) {
    body.innerHTML = `<h2>${escapeHtml((e as Error).message === 'HTTP 429' ? t('Too many questions at once') : t('Pulse is not answering'))}</h2><div class="as-text"><p>${escapeHtml(t('Try again in a minute.'))}</p></div>${chips([q])}`;
  }
}

function show(body: HTMLElement, a: Answer) {
  const wait = a.canAi;
  body.innerHTML =
    `<h2 class="as-in">${escapeHtml(localNumbers(a.title))}</h2>` +
    `<div class="as-text">${wait ? `<span class="sr">${escapeHtml(t('Putting it into words.'))}</span>${WAIT}` : paragraphs(a.text)}</div>` +
    `<p class="as-by">${wait ? '' : byline(a)}</p>` +
    alertButton(a) +
    (a.symbol && !a.alert ? '<div class="as-chart"></div>' : '') +
    figures(a) +
    coins(a) +
    odds(a) +
    past(a) +
    `<section class="as-more"><h3>${escapeHtml(t('Ask next'))}</h3>${chips(a.next)}</section>` +
    (a.symbol ? `<a class="as-open" href="${escapeHtml(coinHref(a.symbol))}">${escapeHtml(t('Everything about {coin}', { coin: base(a.symbol) }))}</a>` : '');
  if (!a.next.length) body.querySelector('.as-more')!.remove();
  body.querySelector('#as-alert')?.addEventListener('click', () => hit('bot-click'));
  const box = body.querySelector<HTMLElement>('.as-chart');
  if (box) void chart(box, a);
}

$('as-form').addEventListener('submit', (e) => {
  e.preventDefault();
  void put(input.value || (turns ? '' : input.placeholder));
});

document.addEventListener('click', (e) => {
  const button = (e.target as Element).closest<HTMLElement>('[data-ask]');
  if (button) void put(button.dataset.ask!, button.dataset.about ?? about);
});

/** Suggestions from what is happening at this minute, then what never goes out of season. */
async function suggest() {
  const always = [t('What is rising right now?'), t('Will BTC go up?'), t('What usually happens after a pump?')];
  let now: string[] = [];
  try {
    const symbols = [...new Set((await signalHistory(30)).map((s) => s.symbol))].slice(0, 2);
    now = symbols.map((s, i) => (i ? t("What's up with {coin}?", { coin: base(s) }) : t('Why is {coin} moving?', { coin: base(s) })));
  } catch {
    // the rest still stands
  }
  $('as-try').innerHTML = chips([...now, ...always]);
}

void siteLinks()
  .then((l) => {
    links = l;
    $('as-ai').hidden = !l.ai;
  })
  .catch(() => undefined)
  .finally(() => {
    const asked = new URLSearchParams(location.hash.slice(1));
    const q = asked.get('q');
    if (q) void put(q, asked.get('c'));
    else if (matchMedia('(hover: hover)').matches) input.focus();
  });
void suggest();
