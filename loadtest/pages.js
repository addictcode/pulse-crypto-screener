// Visitors of the simple pages: the coin pages and lists the backend writes, the feed, the learn
// articles and questions to Pulse (/ask/, answered by rules: no key, no paid requests).
// VISITS new visitors a second (default 20) for HOLD (default 1m); each opens a page with its
// scripts, makes the calls that page makes, and is gone. Half of them come to a coin's page.
//   loadtest/run.sh pages -e VISITS=50
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { BASE, get, page, params } from './common.js';

export const options = {
  scenarios: {
    pages: {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.VISITS || 20),
      timeUnit: '1s',
      duration: __ENV.HOLD || '1m',
      preAllocatedVUs: 100,
      maxVUs: 1000,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.001'],
    dropped_iterations: ['count<1'],
    // a threshold of its own makes k6 print the numbers of each address
    ...Object.fromEntries(['page coin', 'page top', 'page feed', 'page learn', 'page ask', '/api/coin', '/api/summary', '/api/ask', '/sitemap-coins.xml', 'asset']
      .map((name) => [`http_req_duration{name:${name}}`, ['p(95)<500']])),
  },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

const QUESTIONS = [
  ['ru', (coin) => `что с ${coin}`],
  ['en', (coin) => `why is ${coin} moving`],
  ['ru', () => 'что сейчас растёт'],
  ['en', () => 'what is falling'],
  ['ru', () => 'что такое фандинг'],
  ['en', () => 'should I buy now'],
];

function ask(ip, coin, n) {
  const [lang, text] = QUESTIONS[n % QUESTIONS.length];
  const asked = params(ip, '/api/ask');
  const res = http.post(`${BASE}/api/ask`, JSON.stringify({ q: text(coin), lang, ai: false }),
    { ...asked, headers: { ...asked.headers, 'Content-Type': 'application/json' } });
  check(res, { '/api/ask answers': (r) => r.status === 200 && (r.json('text') || '').length > 0 });
}

export default function () {
  // every visit is a person of its own: the limits per address are not what is measured
  const n = exec.scenario.iterationInTest;
  const ip = `198.${18 + ((n >> 16) & 1)}.${(n >> 8) & 255}.${n & 255}`;
  const coin = `FAKE${String(n % 530).padStart(3, '0')}`;
  const ru = n % 4 < 2 ? '/ru' : '';
  switch (n % 10) {
    case 5:
    case 6:
      page(ip, `${ru}/top/${['gainers', 'losers'][n % 2]}/`, 'page top');
      break;
    case 7:
      page(ip, `${ru}/feed/`, 'page feed');
      get(ip, '/api/signals?limit=50', '/api/signals');
      get(ip, '/api/summary');
      break;
    case 8:
      page(ip, `${ru}/learn/funding/`, 'page learn');
      break;
    case 9:
      page(ip, `${ru}/ask/`, 'page ask');
      for (let i = 0; i < 3; i++) ask(ip, coin, n + i);
      break;
    default:
      page(ip, `${ru}/coin/${coin}/`, 'page coin');
      get(ip, `/api/coin?symbol=${coin}USDT`, '/api/coin');
  }
  if (n % 200 === 0) get(ip, '/sitemap-coins.xml');
}
