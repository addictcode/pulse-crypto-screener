import { describe, expect, it } from 'vitest';

import { ES } from './locale-es';
import { PRIVACY } from './locale-privacy';
import { RU } from './locale-ru';
import { SIMPLE } from './locale-simple';
import { STATUS } from './locale-status';
import { TR } from './locale-tr';

// No page promises where the price goes, in any language. The server's texts have the same check:
// backend/src/test/java/dev/pulse/HonestWordsTest.java.
const PROMISE = {
  en: /\b(will (rise|fall|grow|drop|pump|dump|go (up|down)|continue)|going to (rise|fall|pump|dump)|guarantee\w*|profit\w*|(buy|sell) now|sure thing|can't lose|expected to|likely to)\b/i,
  ru: /выраст(ет|ут)|упад(ёт|ет|ут)|пойд(ёт|ет) (вверх|вниз|выше|ниже)|будет (расти|падать)|продолжит|гарант|прибыл|заработа(ешь|ть|й)|покупай|продавай|скорее всего/i,
  es: /subirá|bajará|caerá|va a (subir|bajar|caer)|garantiza|gananci|compra ahora|vende ahora|probablemente/i,
  tr: /yükselecek|düşecek|artacak|garanti|kazanç|kâr |hemen (al|sat)|muhtemelen/i,
};

/** Questions people ask, an alert's words, and a line about trades already counted. */
const ALLOWED = new Set([
  'Вырастет ли BTC?', 'Вырастет ли {coin}?', 'Сообщи, если {coin} упадёт на 5%',
  'Меньше убыточных сделок, но и прибыльные меньше: счёт выше пересчитывается',
]);

const russian = { ...RU, ...SIMPLE, ...PRIVACY, ...STATUS.ru };
const texts: Array<[keyof typeof PROMISE, string[]]> = [
  ['en', Object.keys(russian)],
  ['ru', Object.values(russian)],
  ['es', Object.values({ ...ES, ...STATUS.es })],
  ['tr', Object.values({ ...TR, ...STATUS.tr })],
];

describe('no page promises where the price goes', () => {
  it.each(texts)('%s', (language, all) => {
    expect(all.length).toBeGreaterThan(100);
    expect(all.filter((text) => PROMISE[language].test(text) && !ALLOWED.has(text))).toEqual([]);
  });

  it('knows a promise when it sees one', () => {
    for (const [language, text] of [['en', 'BTC will rise'], ['ru', 'цена вырастет'], ['es', 'el precio subirá'], ['tr', 'fiyat yükselecek']] as const) {
      expect(text).toMatch(PROMISE[language]);
    }
  });
});
