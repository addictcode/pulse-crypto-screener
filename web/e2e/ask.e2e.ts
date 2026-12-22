import { expect, test, type Page } from '@playwright/test';

import type { Answer, SiteLinks } from '../src/types';
import { fakeBackend, signal } from './backend';

const RULES: Answer = {
  symbol: 'WIFUSDT', topic: 'WHY', title: 'WIF is down 5.3% in an hour', text: ['The rules said this.'], ai: false, canAi: false, left: null,
  figures: [{ label: 'In an hour', value: '−5.30%', tone: 'down', note: '' }, { label: 'Funding', value: '+0.0100%', tone: '', note: 'bets on a rise pay' }],
  event: signal(9, 'DUMP', 'WIFUSDT', 5.3, -1, 2), odds: { kind: 'DUMP', events: 9247, same: 46 },
  past: [{ ...signal(4, 'PUMP', 'WIFUSDT', 3.1, 1, 200), ret1h: -0.8 }], coins: [], alert: null, next: ['Will WIF go up?', 'Large orders in WIF'],
};

/** Answers like the server; returns what was asked. */
async function answers(page: Page, reply: (body: { q: string; symbol: string | null; ai: boolean }) => Partial<Answer> | number, links: Partial<SiteLinks> = {}) {
  await fakeBackend(page, { signals: [], links: { bot: '', channel: '', ...links } });
  const asked: Array<{ q: string; symbol: string | null; ai: boolean }> = [];
  await page.route('**/api/ask', async (route) => {
    const body = route.request().postDataJSON();
    asked.push(body);
    const answer = reply(body);
    if (body.ai) await new Promise((done) => setTimeout(done, 300));
    return typeof answer === 'number' ? route.fulfill({ status: answer }) : route.fulfill({ json: { ...RULES, ...answer } });
  });
  return asked;
}

test('a question is answered with words, numbers, a chart and a hundred dots', async ({ page }) => {
  const asked = await answers(page, () => ({}));
  await page.goto('/ask/');
  await page.getByLabel('Your question').fill('why is WIF falling?');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'WIF is down 5.3% in an hour' })).toBeVisible();
  await expect(page.locator('.as-text')).toHaveText('The rules said this.');
  await expect(page.locator('.as-figures > div')).toHaveCount(2);
  await expect(page.locator('.as-turn .co-chart svg .cs-band')).toHaveCount(1);
  await expect(page.locator('.as-dots i')).toHaveCount(100);
  await expect(page.locator('.as-dots .down')).toHaveCount(46);
  await expect(page.locator('.as-past li')).toContainText('−0.80%');
  // without the model nothing is said about it, and it is not asked
  await expect(page.locator('.as-by')).toBeEmpty();
  expect(asked).toEqual([{ q: 'why is WIF falling?', symbol: null, lang: 'en', ai: false }]);
});

test('the numbers come first, the words of the model when they are ready', async ({ page }) => {
  await answers(page, ({ ai }) => (ai ? { ai: true, text: ['The model said this.'], left: 2 } : { canAi: true, left: 3 }), { ai: true });
  await page.goto('/ask/');
  await expect(page.locator('#as-ai')).toBeVisible();
  await page.goto('/ask/#q=why%20WIF');
  await page.reload();
  await expect(page.locator('.as-figures')).toBeVisible();
  await expect(page.locator('.as-wait')).toBeVisible();
  await expect(page.locator('.as-text')).toHaveText('The model said this.');
  await expect(page.locator('.as-by')).toContainText('Worded by AI');
  await expect(page.locator('.as-by')).toContainText('left today: 2');
});

test('a model that fails leaves the answer of the rules', async ({ page }) => {
  await answers(page, ({ ai }) => (ai ? 500 : { canAi: true, left: 3 }));
  await page.goto('/ask/#q=why%20WIF');
  await expect(page.locator('.as-text')).toHaveText('The rules said this.');
});

test('used up for today: says so and still answers', async ({ page }) => {
  await answers(page, () => ({ left: 0 }), { premium: true });
  await page.goto('/ask/#q=why%20WIF');
  await expect(page.locator('.as-text')).toHaveText('The rules said this.');
  await expect(page.locator('.as-by')).toContainText('used up');
  await expect(page.locator('.as-by a')).toHaveAttribute('href', '/premium/');
});

test('the next question keeps the coin, and the talk grows', async ({ page }) => {
  const asked = await answers(page, () => ({}));
  await page.goto('/ask/#q=why%20WIF');
  await page.getByRole('button', { name: 'Will WIF go up?' }).click();
  await expect(page.locator('.as-turn')).toHaveCount(2);
  await expect(page.locator('.as-turn').last().locator('h2')).toBeVisible();
  expect(asked[1]).toMatchObject({ q: 'Will WIF go up?', symbol: 'WIFUSDT' });
  await expect(page.locator('#as-form')).toBeInViewport();
});

test('an alert asked for in words opens the bot with it', async ({ page }) => {
  const alert = { alert: { symbol: 'WIFUSDT', level: 0.8, start: 'alert-WIF-0_8' }, figures: [], odds: null, past: [] };
  await answers(page, () => alert, { bot: 'pulse_bot' });
  await page.goto('/ask/#q=tell%20me%20when%20WIF%20falls%205%25');
  await expect(page.getByRole('link', { name: 'Set it in Telegram' })).toHaveAttribute('href', 'https://t.me/pulse_bot?start=alert-WIF-0_8');
  await answers(page, () => alert);
  await page.reload();
  await expect(page.locator('.as-turn')).toContainText('it is not open yet');
});

test('a question is text, never markup', async ({ page }) => {
  await answers(page, () => ({ text: ['<img src=x onerror=alert(1)>'], title: '<b>x</b>' }));
  await page.goto(`/ask/#q=${encodeURIComponent('<img src=x> WIF')}`);
  await expect(page.locator('.as-q')).toHaveText('<img src=x> WIF');
  await expect(page.locator('.as-turn h2')).toHaveText('<b>x</b>');
  await expect(page.locator('.as-turn img')).toHaveCount(0);
});

test('too many questions and no answer both say what to do', async ({ page }) => {
  await answers(page, () => 429);
  await page.goto('/ask/#q=why%20WIF');
  await expect(page.locator('.as-turn h2')).toHaveText('Too many questions at once');
  await expect(page.locator('.as-turn').getByRole('button', { name: 'why WIF' })).toBeVisible();
});

test('the feed leads to the answer, in the language of the page', async ({ page }) => {
  await answers(page, () => ({}));
  await page.goto('/ru/feed/');
  await page.getByLabel('Твой вопрос').press('Enter');
  await expect(page).toHaveURL(/\/ru\/ask\/#q=/);
  await expect(page.locator('.as-q')).toHaveText('что с BTC?');
});

test("a coin's page asks about that coin", async ({ page }) => {
  const asked = await answers(page, () => ({}));
  await page.goto('/coin/WIF/');
  await page.getByRole('link', { name: 'Will WIF go up?' }).click();
  await expect(page.locator('.as-turn h2')).toBeVisible();
  expect(asked.at(-1)).toMatchObject({ q: 'Will WIF go up?', symbol: 'WIFUSDT', lang: 'en' });
});
