// The articles at /learn/, in both languages. Built into plain HTML by seo.ts, so a search engine
// reads them without running a script. Facts about how the market works; never where a price goes.

export interface Words {
  title: string;
  description: string;
  /** Paragraphs; a string that starts with "## " is a heading, "- a | b | c" is a list. */
  text: string[];
}

export interface Article {
  slug: string;
  en: Words;
  ru: Words;
  /** The live list that shows what the article is about. */
  live: string;
}

export const ARTICLES: Article[] = [
  {
    slug: 'liquidations',
    live: 'liquidations',
    en: {
      title: 'What a liquidation is in crypto',
      description: 'Why an exchange closes a trade by force, what a wave of liquidations looks like and what the numbers leave out.',
      text: [
        'A liquidation is a trade the exchange closed by force. It happens to trades with leverage, where a person puts down a small deposit and controls a much larger sum.',
        '## How it comes to that',
        'Say someone deposits $100 and opens a trade of $1,000: leverage of ten. If the price moves 10% against them, the loss equals the whole deposit. The exchange does not wait for that point. It closes the trade a little earlier, while the deposit still covers the loss.',
        'A trade that bets on a rise is called a long; closing it means selling. A trade that bets on a fall is a short; closing it means buying.',
        '## Why they come in waves',
        'Forced sales push the price lower, and that brings the next trades to their limit. They are closed by force as well, which pushes the price further. The same works upwards with shorts. This is why a sharp move and a burst of liquidations are often seen together.',
        '## What the numbers leave out',
        '- Binance publishes at most one liquidation per pair every second, so in a violent minute the real sum is larger than any site shows. | A large sum says how many trades were closed, not that the move is over. | Which side was liquidated describes the past move and does not name the next one.',
        'Pulse shows a liquidation as an event of the market and does not turn it into advice.',
      ],
    },
    ru: {
      title: 'Что такое ликвидация в крипте',
      description: 'Почему биржа закрывает сделку принудительно, как выглядит волна ликвидаций и чего не видно в цифрах.',
      text: [
        'Ликвидация это сделка, которую биржа закрыла принудительно. Так бывает со сделками с плечом: человек вносит небольшой залог и управляет суммой намного больше.',
        '## Как до этого доходит',
        'Допустим, человек внёс $100 и открыл сделку на $1000, то есть с плечом 10. Если цена уйдёт против него на 10%, убыток сравняется со всем залогом. Биржа этого не ждёт: она закрывает сделку чуть раньше, пока залога ещё хватает на убыток.',
        'Сделка на рост называется лонгом, закрыть её значит продать. Сделка на падение называется шортом, закрыть её значит купить.',
        '## Почему они идут волнами',
        'Принудительные продажи толкают цену ниже, и до своего предела доходят следующие сделки. Их тоже закрывают, цена идёт ещё дальше. С шортами то же самое работает вверх. Поэтому резкое движение и всплеск ликвидаций часто видны вместе.',
        '## Чего не видно в цифрах',
        '- Binance публикует не больше одной ликвидации на пару в секунду, поэтому в бурную минуту настоящая сумма больше, чем показывает любой сайт. | Большая сумма говорит, сколько сделок закрыто, а не что движение закончилось. | То, какую сторону ликвидировало, описывает прошедшее движение и не называет следующее.',
        'Pulse показывает ликвидацию как событие рынка и не превращает её в совет.',
      ],
    },
  },
  {
    slug: 'funding',
    live: 'funding',
    en: {
      title: 'What the funding rate is',
      description: 'Who pays whom in perpetual futures, how to read a positive and a negative rate and why an extreme one is not a signal by itself.',
      text: [
        'Funding is a payment between traders. Every few hours one side of the market pays the other, and the exchange only passes the money on.',
        '## Why it exists',
        'Most crypto futures are perpetual: they have no end date. An ordinary future meets the real price of the coin on its last day. A perpetual one has no such day, so its price needs another way to stay close to the coin. Funding is that way.',
        '## How to read it',
        '- Above zero: those betting on a rise pay those betting on a fall. The future costs more than the coin itself. | Below zero: those betting on a fall pay. The future costs less than the coin. | Close to zero: neither side is in a clear majority.',
        'The payment is counted from the full size of the trade and not from the deposit. At a rate of 0.1% and leverage of ten, one payment takes 1% of the deposit.',
        '## What an extreme rate means',
        'It means that one side is crowded and pays noticeably to stay in the trade. It does not say when that ends: the rate can stay extreme for days while the price keeps going the same way.',
        'The time between payments differs from pair to pair, so compare the rates of two pairs only after checking how often each one is paid.',
      ],
    },
    ru: {
      title: 'Что такое фандинг',
      description: 'Кто кому платит на бессрочных фьючерсах, как читать ставку выше и ниже нуля и почему крайняя ставка сама по себе не сигнал.',
      text: [
        'Фандинг это платёж между трейдерами. Раз в несколько часов одна сторона рынка платит другой, а биржа только передаёт деньги.',
        '## Зачем он нужен',
        'Большинство криптофьючерсов бессрочные: у них нет даты окончания. Обычный фьючерс в последний день сходится с настоящей ценой монеты. У бессрочного такого дня нет, и держаться рядом с монетой ему помогает фандинг.',
        '## Как его читать',
        '- Выше нуля: те, кто ставит на рост, платят тем, кто ставит на падение. Фьючерс стоит дороже самой монеты. | Ниже нуля: платят те, кто ставит на падение. Фьючерс дешевле монеты. | Около нуля: явного перевеса нет ни у кого.',
        'Платёж считается от полного размера сделки, а не от залога. При ставке 0,1% и плече 10 один платёж забирает 1% залога.',
        '## Что значит крайняя ставка',
        'Она значит, что на одной стороне тесно и за место там заметно платят. Когда это закончится, она не говорит: ставка может оставаться крайней несколько дней, а цена всё это время идти туда же.',
        'Платежи у разных пар идут с разной частотой, поэтому сравнивать ставки двух пар стоит, только проверив, как часто платят по каждой.',
      ],
    },
  },
  {
    slug: 'open-interest',
    live: 'volume',
    en: {
      title: 'What open interest is',
      description: 'How open interest differs from volume and what its growth and fall say about a coin.',
      text: [
        'Open interest is the total size of all futures trades that are open right now. Volume counts how much was traded; open interest counts how much is still held.',
        '## A simple example',
        'Two people make a trade with each other: one bets $1,000 on a rise, the other $1,000 on a fall. Volume grows by $1,000, and open interest grows by $1,000 too. An hour later both close the trade. Volume grows again, but open interest returns to where it was.',
        '## How to read a change',
        '- It grows: new trades are being opened, so new money is entering the coin. | It falls: trades are being closed, by choice or by force. | It stays put while the volume is high: trades pass from hand to hand.',
        'Every open trade has two sides, so growing open interest never says that “everyone is buying”. For each bet on a rise there is a bet on a fall of the same size.',
        '## What to keep in mind',
        'Open interest is often given in dollars. Then it grows when the price grows, even if nobody opened anything new. Pulse compares its size over 15 minutes and calls out only fast changes.',
      ],
    },
    ru: {
      title: 'Что такое открытый интерес',
      description: 'Чем открытый интерес отличается от объёма и что говорят о монете его рост и падение.',
      text: [
        'Открытый интерес это общий размер всех фьючерсных сделок, которые открыты прямо сейчас. Объём считает, сколько наторговали, а открытый интерес считает, сколько ещё держат.',
        '## Простой пример',
        'Два человека заключают сделку друг с другом: один ставит $1000 на рост, другой $1000 на падение. Объём вырос на $1000, открытый интерес тоже вырос на $1000. Через час оба закрывают сделку. Объём снова вырос, а открытый интерес вернулся к прежнему.',
        '## Как читать изменение',
        '- Растёт: открывают новые сделки, значит, в монету заходят новые деньги. | Падает: сделки закрывают, сами или принудительно. | Стоит на месте при большом объёме: сделки переходят из рук в руки.',
        'У каждой открытой сделки две стороны, поэтому рост открытого интереса никогда не значит, что «все покупают». На каждую ставку на рост есть ставка на падение того же размера.',
        '## О чём помнить',
        'Открытый интерес часто считают в долларах. Тогда он растёт вместе с ценой, даже если никто не открыл ничего нового. Pulse сравнивает его размер за 15 минут и отмечает только быстрые изменения.',
      ],
    },
  },
  {
    slug: 'pumps',
    live: 'gainers',
    en: {
      title: 'What a crypto pump is and what happens after it',
      description: 'How to tell a sharp rise from an ordinary one, and what 60,329 measured signals showed about the hour after.',
      text: [
        'A pump is a sharp rise in price over minutes. A sharp fall is called a dump. The words are sometimes used for a planned manipulation, but from the outside only the move itself is visible, not its cause.',
        '## How Pulse spots one',
        'The size of the move alone is not enough: for a wild coin 2% in five minutes is an ordinary day, for bitcoin it is an event. So Pulse compares the move with the way this coin usually behaves, and looks at whether the trading behind it is busier than usual.',
        '## What comes next',
        'We replayed our own rules on 91 days of Binance’s archive, 150 pairs, and followed 60,329 signals for an hour each.',
        '- The price went the signal’s way in 44–48% of cases. That is no better than a coin toss. | The hour after a signal was 1.3 to 2.4 times livelier than an ordinary hour. The movement went either way.',
        'So a pump tells you that the coin has woken up. It does not tell you that the rise will go on, and it does not tell you that it will be given back.',
        '## What usually goes wrong',
        '- People enter at the very top because the rise is already visible to everyone. | On a small coin a single order moves the price, and it is hard to leave at the price on the screen. | With leverage, an ordinary swing of a lively hour is enough to be liquidated.',
      ],
    },
    ru: {
      title: 'Что такое памп и что бывает после него',
      description: 'Как отличить резкий рост от обычного и что показали 60 329 измеренных сигналов о следующем часе.',
      text: [
        'Памп это резкий рост цены за минуты. Резкое падение называют дампом. Иногда так называют и спланированную манипуляцию, но снаружи видно только само движение, а не его причину.',
        '## Как его замечает Pulse',
        'Одного размера движения мало: для беспокойной монеты 2% за пять минут это обычный день, для биткоина это событие. Поэтому Pulse сравнивает движение с тем, как эта монета ведёт себя обычно, и смотрит, торгуют ли ею активнее обычного.',
        '## Что бывает дальше',
        'Мы прогнали свои правила по архиву Binance за 91 день, по 150 парам, и проследили 60 329 сигналов, каждый в течение часа.',
        '- Цена шла в сторону сигнала в 44–48% случаев. Это не лучше монетки. | Час после сигнала был в 1,3–2,4 раза живее обычного. Движение шло в обе стороны.',
        'То есть памп говорит, что монета проснулась. Он не говорит, что рост продолжится, и не говорит, что цена вернётся обратно.',
        '## На чём обычно ошибаются',
        '- Заходят на самом верху, потому что рост уже видят все. | На маленькой монете цену двигает одна заявка, и выйти по цене с экрана трудно. | С плечом хватает обычного колебания живого часа, чтобы сделку ликвидировало.',
      ],
    },
  },
];

const INDEX = {
  en: { title: 'Crypto futures in plain words', description: 'Short guides to liquidations, funding, open interest and pumps: what the words mean and what the numbers do not say.', lede: 'Four short guides. What the words mean, and what the numbers do not say.', live: 'See it live', others: 'More guides' },
  ru: { title: 'Криптофьючерсы простыми словами', description: 'Короткие разборы: ликвидации, фандинг, открытый интерес и пампы. Что значат слова и о чём цифры молчат.', lede: 'Четыре коротких разбора. Что значат слова и о чём цифры молчат.', live: 'Посмотреть вживую', others: 'Другие разборы' },
};

/** Text for HTML; a space inside a number never breaks the line (60 329). */
export const esc = (s: string) => s.replace(/(\d) (?=\d{3}(?!\d))/g, '$1\u00a0').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

export interface LearnPage {
  file: string;
  title: string;
  description: string;
  body: string;
}

const link = (a: Article, ru: boolean) => `<li><a href="${ru ? '/ru' : ''}/learn/${a.slug}/"><b>${esc(a[ru ? 'ru' : 'en'].title)}</b><span>${esc(a[ru ? 'ru' : 'en'].description)}</span></a></li>`;

/** Every page of /learn/ in one language: the list and the articles. */
export function learnPages(ru: boolean): LearnPage[] {
  const w = INDEX[ru ? 'ru' : 'en'];
  const pages: LearnPage[] = [{
    file: 'learn/index.html',
    title: w.title,
    description: w.description,
    body: `<h1>${esc(w.title)}</h1>\n<p class="si-lede">${esc(w.lede)}</p>\n<ul class="le-index">${ARTICLES.map((a) => link(a, ru)).join('\n')}</ul>`,
  }];
  for (const article of ARTICLES) {
    const { title, description, text } = article[ru ? 'ru' : 'en'];
    const paragraphs = text.map((p, i) => {
      if (p.startsWith('## ')) return `<h2>${esc(p.slice(3))}</h2>`;
      if (p.startsWith('- ')) return `<ul>${p.slice(2).split(' | ').map((item) => `<li>${esc(item)}</li>`).join('')}</ul>`;
      return `<p${i === 0 ? ' class="si-lede"' : ''}>${esc(p)}</p>`;
    });
    pages.push({
      file: `learn/${article.slug}/index.html`,
      title: `${title} | Pulse`,
      description,
      body: `<article class="le-article"><h1>${esc(title)}</h1>\n${paragraphs.join('\n')}\n</article>\n`
        + `<p><a class="si-btn" id="le-act" href="${ru ? '/ru' : ''}/top/${article.live}/">${esc(w.live)}</a></p>\n`
        + `<nav><h2>${esc(w.others)}</h2><ul class="le-index">${ARTICLES.filter((a) => a !== article).map((a) => link(a, ru)).join('\n')}</ul></nav>`,
    });
  }
  return pages;
}

/** The part of <head> an article brings with it. */
export const learnHead = (page: LearnPage) =>
  `<title>${esc(page.title)}</title>\n<meta name="description" content="${esc(page.description)}">\n<meta property="og:title" content="${esc(page.title)}">\n<meta property="og:description" content="${esc(page.description)}">`;
