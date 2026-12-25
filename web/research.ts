// The studies at /research/, in both languages: research/*.md told in plain words, with charts. Built
// into plain HTML by seo.ts, as the articles of learn.ts are. The charts are HTML and CSS: they need no
// script and their text stays readable on a phone. Every number is copied from the reports, and
// src/research.test.ts holds them to it.
import { esc, type LearnPage } from './learn';

/** value, low and high of the 95% interval */
export type Interval = [number, number, number];

/** The half of the data kept aside for checking, 15 September to 30 October 2026. */
export const NUMBERS = {
  signals: 60_329,
  days: 91,
  pairs: 150,
  /** research/signals-2026-10.md: price an hour later in the signal's direction */
  after: [
    { key: 'PUMP', n: 5_935, share: 44, move: [0.102, -0.078, 0.287] as Interval },
    { key: 'DUMP', n: 5_454, share: 45, move: [-0.273, -0.442, -0.094] as Interval },
    { key: 'VOLUME', n: 21_685, share: 46, move: [0, -0.052, 0.057] as Interval },
  ],
  /** the four filters: difference between the two groups an hour later, first and second half */
  filters: [
    { key: 'H1', first: [-0.529, -0.92, -0.113] as Interval, second: [0.021, -0.216, 0.298] as Interval },
    { key: 'H2', first: [-0.012, -0.358, 0.35] as Interval, second: [0.021, -0.212, 0.26] as Interval },
    { key: 'H3', first: [-0.007, -0.519, 0.517] as Interval, second: [0.058, -0.257, 0.37] as Interval },
    { key: 'H4', first: [0.058, -0.208, 0.299] as Interval, second: [-0.089, -0.253, 0.072] as Interval },
  ],
  /** research/oi-funding-2026-11.md: the hour after a signal against the pair's usual hour */
  livelier: [
    { key: 'OPEN_INTEREST', n: 1_844, times: [2.36, 1.96, 3.21] as Interval, share: 61 },
    { key: 'PUMP', n: 5_680, times: [1.82, 1.74, 1.91] as Interval, share: 56 },
    { key: 'DUMP', n: 5_246, times: [1.57, 1.47, 1.67] as Interval, share: 53 },
    { key: 'VOLUME', n: 21_690, times: [1.25, 1.18, 1.33] as Interval, share: 45 },
    { key: 'FUNDING', n: 583, times: [1, 0.9, 1.09] as Interval, share: 36 },
  ],
};

const NAMES: Record<string, [string, string]> = {
  PUMP: ['Pump', 'Памп'],
  DUMP: ['Dump', 'Дамп'],
  VOLUME: ['Volume burst', 'Всплеск объёма'],
  OPEN_INTEREST: ['Open interest', 'Открытый интерес'],
  FUNDING: ['Funding', 'Фандинг'],
  H1: ['Heavy volume', 'Большой объём'],
  H2: ['US hours', 'Часы США'],
  H3: ['With the 4 hour trend', 'По тренду 4 часов'],
  H4: ['Liquid coins', 'Ликвидные монеты'],
};

interface Row {
  name: string;
  /** what the row shows, as text beside the mark */
  value: string;
  at: number;
  /** a bar from zero, or an interval around the point */
  from: number;
  to: number;
  bar: boolean;
  n?: number;
}

interface Chart {
  title: string;
  note: string;
  min: number;
  max: number;
  /** the line everything is compared with */
  ref: number;
  ticks: Array<[number, string]>;
  rows: Row[];
}

const pc = (chart: Chart, v: number) => `${(Math.min(1, Math.max(0, (v - chart.min) / (chart.max - chart.min))) * 100).toFixed(1)}%`;

function draw(chart: Chart): string {
  const rows = chart.rows.map((r) => {
    const left = pc(chart, r.from);
    const width = `${(((Math.min(r.to, chart.max) - Math.max(r.from, chart.min)) / (chart.max - chart.min)) * 100).toFixed(1)}%`;
    return `<li title="${esc(`${r.name}: ${r.value}`)}"><span class="re-name">${esc(r.name)}</span><span class="re-value">${esc(r.value)}</span>`
      + `<span class="re-track" aria-hidden="true"><i class="${r.bar ? 're-bar' : 're-range'}" style="left:${left};width:${width}"></i>${r.bar ? '' : `<i class="re-dot" style="left:${pc(chart, r.at)}"></i>`}<i class="re-ref" style="left:${pc(chart, chart.ref)}"></i></span></li>`;
  });
  // a label at the very edge grows inwards, or it would stick out of the chart
  const ticks = chart.ticks.map(([v, label]) => `<span${v === chart.min ? ' class="first"' : v === chart.max ? ' class="last"' : ''} style="left:${pc(chart, v)}">${esc(label)}</span>`);
  return `<figure class="re-chart"><figcaption><b>${esc(chart.title)}</b><span>${esc(chart.note)}</span></figcaption>`
    + `<ul>${rows.join('')}</ul><div class="re-ticks" aria-hidden="true">${ticks.join('')}</div></figure>`;
}

const LOCALE = { en: 'en-US', ru: 'ru-RU' };
type Lang = keyof typeof LOCALE;

const num = (v: number, lang: Lang, digits = 0) => v.toLocaleString(LOCALE[lang], { minimumFractionDigits: digits, maximumFractionDigits: digits });
const signed = (v: number, lang: Lang) => `${v > 0 ? '+' : v < 0 ? '−' : ''}${num(Math.abs(v), lang, 2)}%`;
const name = (key: string, lang: Lang) => NAMES[key][lang === 'ru' ? 1 : 0];

function charts(lang: Lang): Record<string, Chart> {
  const ru = lang === 'ru';
  const of = (n: number) => (ru ? `из ${num(n, lang)}` : `of ${num(n, lang)}`);
  const span = ([, low, high]: Interval) => (ru ? `от ${signed(low, lang)} до ${signed(high, lang)}` : `${signed(low, lang)} to ${signed(high, lang)}`);
  return {
    share: {
      title: ru ? 'Как часто через час цена была там, куда указывал сигнал' : 'How often the price was where the signal pointed an hour later',
      note: ru ? 'Линия посередине это монетка, 50%' : 'The line in the middle is a coin, 50%',
      min: 0, max: 100, ref: 50, ticks: [[0, '0%'], [50, '50%'], [100, '100%']],
      rows: NUMBERS.after.map((r) => ({ name: name(r.key, lang), value: `${r.share}% ${of(r.n)}`, at: r.share, from: 0, to: r.share, bar: true })),
    },
    move: {
      title: ru ? 'Средний ход за час в сторону сигнала' : 'Average move in the signal’s direction, one hour',
      note: ru ? 'Точка это среднее, полоса это 95% интервал. Комиссия за вход и выход около 0,10%' : 'The dot is the average, the band its 95% interval. Fees for getting in and out are about 0.10%',
      min: -0.6, max: 0.6, ref: 0, ticks: [[-0.5, signed(-0.5, lang)], [0, '0'], [0.5, signed(0.5, lang)]],
      rows: NUMBERS.after.map((r) => ({ name: name(r.key, lang), value: `${signed(r.move[0], lang)} (${span(r.move)})`, at: r.move[0], from: r.move[1], to: r.move[2], bar: false })),
    },
    filters: {
      title: ru ? 'Помогает ли отбор: разница через час, проверочная половина' : 'Does picking help: the difference an hour later, the checking half',
      note: ru ? 'Полоса, которая накрывает ноль, значит «разницы не видно»' : 'A band that covers zero means no difference was found',
      min: -0.6, max: 0.6, ref: 0, ticks: [[-0.5, signed(-0.5, lang)], [0, '0'], [0.5, signed(0.5, lang)]],
      rows: NUMBERS.filters.map((r) => ({ name: name(r.key, lang), value: `${signed(r.second[0], lang)} (${span(r.second)})`, at: r.second[0], from: r.second[1], to: r.second[2], bar: false })),
    },
    livelier: {
      title: ru ? 'Во сколько раз час после сигнала размашистее обычного' : 'How many times bigger the hour after a signal is',
      note: ru ? 'Линия это обычный час той же пары, ×1. Полоса это 95% интервал' : 'The line is the same pair’s usual hour, ×1. The band is the 95% interval',
      min: 0, max: 3.5, ref: 1, ticks: [[0, '0'], [1, '×1'], [2, '×2'], [3, '×3']],
      rows: NUMBERS.livelier.map((r) => ({
        name: name(r.key, lang),
        value: `×${num(r.times[0], lang, 2)} (${ru ? `от ×${num(r.times[1], lang, 2)} до ×${num(r.times[2], lang, 2)}` : `×${num(r.times[1], lang, 2)} to ×${num(r.times[2], lang, 2)}`})`,
        at: r.times[0], from: r.times[1], to: r.times[2], bar: false,
      })),
    },
    often: {
      title: ru ? 'Сколько часов после сигнала вышли живее обычного' : 'How many of those hours were livelier than usual',
      note: ru ? 'Линия это половина' : 'The line is one half',
      min: 0, max: 100, ref: 50, ticks: [[0, '0%'], [50, '50%'], [100, '100%']],
      rows: NUMBERS.livelier.map((r) => ({ name: name(r.key, lang), value: `${r.share}% ${of(r.n)}`, at: r.share, from: 0, to: r.share, bar: true })),
    },
  };
}

interface Words {
  title: string;
  description: string;
  /** As in learn.ts, and "@name" puts a chart in. */
  text: string[];
}

export interface Study {
  slug: string;
  /** the report itself, in the repository */
  report: string;
  en: Words;
  ru: Words;
}

export const STUDIES: Study[] = [
  {
    slug: 'signals',
    report: 'signals-2026-10.md',
    en: {
      title: 'We tested 60,329 crypto signals',
      description: 'Does the price go where a pump, a dump or a volume burst points? 91 days of Binance futures, 150 pairs, an honest answer with charts.',
      text: [
        'We took the rules by which Pulse spots a pump, a dump or a burst of volume, ran them over 91 days of Binance futures and looked where the price was an hour later. In short: a coin toss would have done no worse.',
        '## Where the price went',
        '@share',
        'Slightly less than half in every kind. A sharp move is a little more often followed by a small step back than by more of the same.',
        '## How far it went',
        '@move',
        'After pumps and volume the average cannot be told from zero, and it is about the size of the fees or smaller. After dumps the price tended to bounce rather than fall on: by 0.27% on average. But on the first half of the data the same thing was within chance, so it is an observation about one period, not a rule.',
        '## Can the good ones be picked out?',
        'We wrote down four popular ideas before looking: heavy volume confirms a move, US hours carry it further, the 4 hour trend helps, liquid coins behave better.',
        '@filters',
        'None of them held. The first one shows why it matters to check twice. On the first half of the data moves on heavy volume did worse by 0.53%, and the interval did not touch zero: it looked like a finding. On the second half the difference was gone.',
        '## What signals are for',
        'They tell you what is happening, not what comes next. And they do mark something real: the hour after them is livelier than usual. That is the second study.',
        '## How it was done',
        '- Data: one minute candles of 150 most traded crypto perpetuals from Binance’s public archive, 1 August to 30 October 2026. | 60,329 signals: 9,956 pumps, 9,247 dumps, 41,126 bursts of volume. | The period was split in half by time. The charts show the second half, which was only used for checking. | The intervals come from resampling whole days: signals of one crash are not independent of each other.',
        '## What it does not cover',
        '- The replay sees a signal when a minute closes, the live Pulse within seconds. | The pairs were chosen by turnover on the last day, so coins that died on the way are missing. | Liquidations and walls cannot be restored from candles and were not tested. | Fees and slippage are not subtracted: with them every result is worse. | Three months of one market. Another season may look different.',
      ],
    },
    ru: {
      title: 'Мы проверили 60 329 крипто-сигналов',
      description: 'Идёт ли цена туда, куда указывает памп, дамп или всплеск объёма? 91 день фьючерсов Binance, 150 пар и честный ответ с графиками.',
      text: [
        'Мы взяли правила, по которым Pulse замечает памп, дамп и всплеск объёма, прогнали их по 91 дню фьючерсов Binance и посмотрели, где была цена через час. Коротко: монетка справилась бы не хуже.',
        '## Куда шла цена',
        '@share',
        'Во всех трёх случаях чуть меньше половины. После резкого движения небольшой откат случается немного чаще, чем продолжение.',
        '## Как далеко она уходила',
        '@move',
        'После пампов и всплесков объёма среднее не отличить от нуля, и оно размером с комиссию или меньше. После дампов цена скорее отскакивала, чем падала дальше: в среднем на 0,27%. Но на первой половине данных то же самое укладывалось в случайность, так что это наблюдение про один период, а не правило.',
        '## Можно ли выбрать хорошие?',
        'Мы заранее записали четыре популярные идеи: большой объём подтверждает движение, в часы США оно идёт дальше, тренд 4 часов помогает, ликвидные монеты ведут себя лучше.',
        '@filters',
        'Не сработала ни одна. На первой видно, зачем проверять дважды. На первой половине данных движения на большом объёме шли хуже на 0,53%, и интервал не задевал ноль: выглядело как находка. На второй половине разница исчезла.',
        '## Зачем тогда сигналы',
        'Они говорят, что происходит, а не что будет дальше. И отмечают они вещь настоящую: час после них живее обычного. Об этом второе исследование.',
        '## Как считали',
        '- Данные: минутные свечи 150 самых торгуемых крипто-перпетуалов из открытого архива Binance, с 1 августа по 30 октября 2026. | 60 329 сигналов: 9 956 пампов, 9 247 дампов, 41 126 всплесков объёма. | Период разделили пополам по времени. На графиках вторая половина, она служила только для проверки. | Интервалы получены перебором целых дней: сигналы одного обвала не независимы друг от друга.',
        '## Чего здесь нет',
        '- Прогон видит сигнал на закрытии минуты, живой Pulse за секунды. | Пары выбраны по обороту в последний день, поэтому монеты, умершие по дороге, не попали. | Ликвидации и стены по свечам не восстановить, их не проверяли. | Комиссия и проскальзывание не вычтены: с ними каждый результат хуже. | Это три месяца одного рынка. В другой сезон может быть иначе.',
      ],
    },
  },
  {
    slug: 'liveness',
    report: 'oi-funding-2026-11.md',
    en: {
      title: 'Is the market livelier after a signal?',
      description: 'Signals do not say where the price goes. But the hour after them moves up to twice as much as usual. The numbers, the charts and the catch.',
      text: [
        'The first study showed that signals do not know the direction. Here the question is another one: will the next hour be bigger than that pair’s usual hour, whichever way it goes? For four kinds of signal out of five, yes.',
        '## By how much',
        '@livelier',
        'We compared the size of the move in the hour after a signal with the average hour of the same pair over the day before. A sharp change in open interest marks the liveliest hours. Funding marks nothing: the hour after it is an ordinary one.',
        '## The catch',
        '@often',
        'The average is pulled up by a few very big hours. After a burst of volume more than half of the hours were quieter than usual, and still the average is a quarter higher. So “livelier” means that a big move is more likely, not that it will come every time.',
        '## Why it is worth knowing',
        'This is knowledge about risk, not about profit. In such an hour the same position swings harder, a stop is hit sooner and leverage bites faster. Which way the price goes stays a coin toss.',
        'That is why Pulse shows a coin that has woken up and never says where it will go.',
        '## How it was done',
        '- Data: the same 150 pairs and 91 days, plus open interest every 5 minutes and funding rates from Binance’s archive. | 63,032 signals of five kinds. The charts show the second half of the period, kept aside for checking. | The usual hour is counted only from hours that ended before the signal: nothing from the future.',
        '## What it does not cover',
        '- The archive may stamp open interest up to 5 minutes early. We repeated the count as if every signal came 5 minutes later: the hour was still ×2.07 instead of ×2.36. | Nearly all funding signals are a negative rate on a few dozen of the same coins. | Restless hours come in clusters in every market. Pulse did not discover this, it shows it in time. | Liquidations are not in the public archive.',
      ],
    },
    ru: {
      title: 'Живее ли рынок после сигнала?',
      description: 'Куда пойдёт цена, сигнал не говорит. Но час после него бывает вдвое размашистее обычного. Цифры, графики и подвох.',
      text: [
        'Первое исследование показало, что направления сигналы не знают. Здесь вопрос другой: будет ли следующий час размашистее обычного часа этой пары, неважно в какую сторону? Для четырёх видов сигналов из пяти ответ «да».',
        '## Насколько',
        '@livelier',
        'Мы сравнили размер хода за час после сигнала со средним часом той же пары за сутки до него. Самые живые часы отмечает резкое изменение открытого интереса. Фандинг не отмечает ничего: час после него обычный.',
        '## Подвох',
        '@often',
        'Среднее вверх тянут редкие очень большие часы. После всплеска объёма больше половины часов вышли тише обычного, а среднее всё равно на четверть выше. То есть «живее» значит, что большой ход вероятнее, а не что он будет каждый раз.',
        '## Зачем это знать',
        'Это знание о риске, а не о прибыли. В такой час та же сделка раскачивается сильнее, стоп задевает раньше, а плечо кусает быстрее. Куда пойдёт цена, по-прежнему решает монетка.',
        'Поэтому Pulse показывает монету, которая проснулась, и никогда не говорит, куда она пойдёт.',
        '## Как считали',
        '- Данные: те же 150 пар и 91 день, плюс открытый интерес каждые 5 минут и ставки фандинга из архива Binance. | 63 032 сигнала пяти видов. На графиках вторая половина периода, отложенная для проверки. | Обычный час считается только по часам, которые закончились до сигнала: из будущего ничего не взято.',
        '## Чего здесь нет',
        '- Архив может помечать открытый интерес на срок до 5 минут раньше. Мы повторили расчёт так, будто каждый сигнал пришёл на 5 минут позже: час всё равно ×2,07 вместо ×2,36. | Почти все сигналы фандинга это отрицательная ставка на нескольких десятках одних и тех же монет. | Беспокойные часы на любом рынке идут кучно. Pulse этого не открыл, он показывает это вовремя. | Ликвидаций в открытом архиве нет.',
      ],
    },
  },
];

const INDEX = {
  en: { title: 'Pulse research', description: 'What signals really show: two studies on months of Binance futures, with charts, limits and method.', lede: 'What signals really show. Two studies on months of real data, with their limits and method.', others: 'The other study', report: 'The full report with every table (in Russian)', act: 'See the market now' },
  ru: { title: 'Исследования Pulse', description: 'Что сигналы показывают на самом деле: два исследования на месяцах фьючерсов Binance, с графиками, ограничениями и методом.', lede: 'Что сигналы показывают на самом деле. Два исследования на месяцах настоящих данных, с ограничениями и методом.', others: 'Второе исследование', report: 'Отчёт целиком, со всеми таблицами', act: 'Посмотреть рынок сейчас' },
};

const link = (s: Study, lang: Lang) => `<li><a href="${lang === 'ru' ? '/ru' : ''}/research/${s.slug}/"><b>${esc(s[lang].title)}</b><span>${esc(s[lang].description)}</span></a></li>`;

/** The studies as a list, also for the page of the guides. */
export const studyLinks = (ru: boolean) => `<h2>${esc(INDEX[ru ? 'ru' : 'en'].title)}</h2>\n<ul class="le-index">${STUDIES.map((s) => link(s, ru ? 'ru' : 'en')).join('\n')}</ul>`;

/** Every page of /research/ in one language: the list and the studies. */
export function researchPages(ru: boolean): LearnPage[] {
  const lang: Lang = ru ? 'ru' : 'en';
  const w = INDEX[lang];
  const figures = charts(lang);
  return [
    {
      file: 'research/index.html',
      title: `${w.title}`,
      description: w.description,
      body: `<h1>${esc(w.title)}</h1>\n<p class="si-lede">${esc(w.lede)}</p>\n<ul class="le-index">${STUDIES.map((s) => link(s, lang)).join('\n')}</ul>`,
    },
    ...STUDIES.map((study): LearnPage => {
      const { title, description, text } = study[lang];
      const parts = text.map((p, i) => {
        if (p.startsWith('@')) return draw(figures[p.slice(1)]);
        if (p.startsWith('## ')) return `<h2>${esc(p.slice(3))}</h2>`;
        if (p.startsWith('- ')) return `<ul>${p.slice(2).split(' | ').map((item) => `<li>${esc(item)}</li>`).join('')}</ul>`;
        return `<p${i === 0 ? ' class="si-lede"' : ''}>${esc(p)}</p>`;
      });
      return {
        file: `research/${study.slug}/index.html`,
        title: `${title} | Pulse`,
        description,
        body: `<article class="le-article"><h1>${esc(title)}</h1>\n${parts.join('\n')}\n`
          + `<p><a href="https://github.com/addictcode/pulse-crypto-screener/blob/main/research/${study.report}" target="_blank" rel="noopener">${esc(w.report)}</a></p>\n</article>\n`
          + `<p><a class="si-btn" id="le-act" href="${ru ? '/ru' : ''}/feed/">${esc(w.act)}</a></p>\n`
          + `<nav><h2>${esc(w.others)}</h2><ul class="le-index">${STUDIES.filter((s) => s !== study).map((s) => link(s, lang)).join('\n')}</ul></nav>`,
      };
    }),
  ];
}
