import { expect, test } from '@playwright/test';

import { BUILD_PORT } from '../playwright.config';
import { fakeBackend, signal } from './backend';

const EVENTS = () => [
  signal(9, 'DUMP', 'WIFUSDT', 5.3, -1, 2),
  signal(8, 'VOLUME', 'SOLUSDT', 5.1, 0, 7),
  signal(7, 'LIQUIDATIONS', 'ETHUSDT', 640_000, -1, 12),
];

test('the feed tells each event in one plain line', async ({ page }) => {
  await fakeBackend(page, { signals: EVENTS() });
  await page.goto('/feed/');
  const rows = page.locator('.ev-row');
  await expect(rows).toHaveCount(3);
  await expect(rows.nth(0)).toContainText('WIF is down 5.3% in 5 min');
  await expect(rows.nth(1)).toContainText('SOL trades 5.1 times more than usual');
  await expect(rows.nth(2)).toContainText('ETH: $640.0K of bets on a rise closed by force in 5 min');
  await expect(rows.nth(0).locator('.ev-spark path')).toHaveCount(1);
});

test('the feed speaks Russian, with Russian numbers', async ({ page }) => {
  await fakeBackend(page, { signals: EVENTS() });
  await page.goto('/ru/feed/');
  await expect(page.locator('h1')).toHaveText('Что происходит сейчас');
  await expect(page.locator('.ev-row').nth(0)).toContainText('WIF падает на 5,3% за 5 мин');
  await expect(page.locator('.ev-row').nth(2)).toContainText('ETH: принудительно закрыто ставок на рост на $640 тыс. за 5 мин');
  await expect(page.locator('.ev-row a').first()).toHaveAttribute('href', '/ru/coin/WIF/#e9');
});

test('news waits behind a button instead of moving the lines', async ({ page }) => {
  const backend = await fakeBackend(page, { signals: EVENTS() });
  await page.goto('/feed/');
  await expect(page.locator('.ev-row')).toHaveCount(3);
  backend.push({ type: 'signals', items: [signal(10, 'PUMP', 'DOGEUSDT', 3.2, 1, 0)] });
  const more = page.getByRole('button', { name: 'Show new events: 1' });
  await expect(more).toBeVisible();
  await expect(page.locator('.ev-row').first()).toContainText('WIF');
  await more.click();
  await expect(page.locator('.ev-row').first()).toContainText('DOGE is up 3.2%');
  await expect(more).toBeHidden();
});

test('the filters narrow the feed, and the choice is kept', async ({ page }) => {
  await fakeBackend(page, { signals: EVENTS() });
  await page.goto('/feed/');
  await expect(page.locator('.ev-row')).toHaveCount(3);
  await page.getByRole('button', { name: 'Sharp moves' }).click();
  await expect(page.locator('.ev-row')).toHaveCount(1);
  await page.reload();
  await expect(page.getByRole('button', { name: 'Sharp moves' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.locator('.ev-row')).toHaveCount(1);
  await page.getByRole('button', { name: 'My coins' }).click();
  await expect(page.locator('#fd-note')).toContainText('You are not following anything yet');
});

test('a coin opens on the event that was tapped, and "back" returns to the feed', async ({ page }) => {
  await fakeBackend(page, { signals: [...EVENTS(), signal(5, 'PUMP', 'WIFUSDT', 2.2, 1, 90)], explain: { en: 'WIF fell fast.', ru: 'WIF быстро упала.', ai: true } });
  await page.goto('/feed/');
  await page.locator('.ev-row').nth(3).locator('a').click();
  await expect(page).toHaveURL(/\/coin\/WIF\/#e5$/);
  await expect(page.locator('h1')).toHaveText('WIF');
  await expect(page.locator('#co-event')).toContainText('Is up 2.2% in 5 min');
  // an hour and a half ago: the hour's chart would not have it
  await expect(page.locator('[data-frame="day"]')).toHaveAttribute('aria-pressed', 'true');
  await expect(page.locator('#co-chart .cs-band')).toHaveCount(1);
  await expect(page.locator('#co-explain')).toHaveText('WIF fell fast.');
  await expect(page.locator('#co-by')).toBeVisible();
  await page.locator('[data-frame="week"]').click();
  await expect(page.locator('[data-frame="week"]')).toHaveAttribute('aria-pressed', 'true');
  await page.locator('#co-back').click();
  await expect(page).toHaveURL(/\/feed\/$/);
});

test('following a coin without the bot keeps it on this site, and the terminal knows it', async ({ page }) => {
  await fakeBackend(page, { signals: EVENTS() });
  await page.goto('/coin/WIF/');
  await page.getByRole('button', { name: 'Add to my coins' }).click();
  await expect(page.getByRole('button', { name: 'Following WIF' })).toHaveAttribute('aria-pressed', 'true');
  await page.goto('/feed/');
  await expect(page.locator('.ev-row').first()).toContainText('following');
  await page.getByRole('button', { name: 'My coins' }).click();
  await expect(page.locator('#fd-coins li')).toHaveCount(1);
  await expect(page.locator('#fd-coins')).toContainText('WIF');
  const lists = await page.evaluate(() => JSON.parse(localStorage.getItem('pulse.watchlists')!) as Array<{ symbols: string[] }>);
  expect(lists[0].symbols).toEqual(['WIFUSDT']);
});

test('with the bot, following opens it on this very coin', async ({ page, context }) => {
  await context.route('https://t.me/**', (route) => route.fulfill({ body: 'telegram' }));
  const backend = await fakeBackend(page, { signals: EVENTS(), links: { bot: 'PulseTestBot', channel: '' } });
  await page.goto('/coin/WIF/');
  const popup = page.waitForEvent('popup');
  await page.getByRole('button', { name: 'Follow in Telegram' }).click();
  expect((await popup).url()).toBe('https://t.me/PulseTestBot?start=coin-WIF');
  await expect.poll(() => backend.hits.map((h) => h.page)).toContain('bot-click');
});

test('a coin that does not exist says so', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/coin/NOPE/');
  await expect(page.locator('h1')).toHaveText('No such coin');
  await expect(page.locator('#co-live')).toBeHidden();
});

test('a coin nothing has happened to still has its chart', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/coin/BTC/');
  await expect(page.locator('#co-event')).toContainText('Nothing sharp has happened to it lately');
  await expect(page.locator('#co-chart svg')).toBeVisible();
  await expect(page.locator('#co-chart .cs-band')).toHaveCount(0);
  await expect(page.locator('#co-why')).toBeHidden();
});

test('an exchange link appears only when set, and says it is advertising', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/coin/WIF/');
  await expect(page.locator('#co-day')).not.toBeEmpty();
  await expect(page.locator('#co-partner')).toBeHidden();
  await fakeBackend(page, { links: { bot: '', channel: '', partner: { name: 'Exchange', url: 'https://exchange.example/{base}?ref=1' } } });
  await page.reload();
  await expect(page.locator('#co-partner a')).toHaveAttribute('href', 'https://exchange.example/WIF?ref=1');
  await expect(page.locator('#co-partner a')).toHaveAttribute('rel', /sponsored/);
  await expect(page.locator('#co-partner')).toContainText('Advertising');
});

test('premium shows no price while it is not on sale', async ({ page }) => {
  await fakeBackend(page, { links: { bot: 'PulseTestBot', channel: '' } });
  await page.goto('/premium/');
  await expect(page.locator('#pr-state')).toContainText('Premium is not on sale');
  await expect(page.locator('#pr-offer')).toBeHidden();
  await page.goto('/feed/');
  await expect(page.locator('#premium-link')).toBeHidden();
});

test('premium on sale shows what the server says', async ({ page }) => {
  await fakeBackend(page, { links: { bot: 'PulseTestBot', channel: '', premium: true }, premium: { enabled: true, stars: 250, days: 30, perksEn: ['More coins'], perksRu: ['Больше монет'] } });
  await page.goto('/ru/premium/');
  await expect(page.locator('#pr-perks li')).toHaveText(['Больше монет']);
  await expect(page.locator('#pr-price')).toHaveText('250 Telegram Stars, дней: 30');
  await expect(page.locator('#pr-buy')).toHaveAttribute('href', 'https://t.me/PulseTestBot?start=premium');
});

test('the language switch of a coin keeps the coin', async ({ page }) => {
  await fakeBackend(page, { signals: EVENTS() });
  await page.goto('/coin/WIF/');
  await page.locator('#lang [data-lang="ru"]').click();
  await expect(page).toHaveURL(/\/ru\/coin\/WIF\/$/);
  await expect(page.locator('#co-body')).toContainText('Цифры за сутки');
  await page.locator('#lang [data-lang="en"]').click();
  await expect(page).toHaveURL(/:\d+\/coin\/WIF\/$/);
});

test.describe('in the production build', () => {
  test.use({ baseURL: `http://localhost:${BUILD_PORT}` });

  test('an article is whole without a script, and its links hold at any depth', async ({ request }) => {
    const study = await (await request.get('/ru/research/signals/')).text();
    expect(study).toContain('rel="canonical" href="https://{{.Host}}/ru/research/signals/"');
    expect(study).toContain('60\u00a0329');
    const html = await (await request.get('/ru/learn/liquidations/')).text();
    expect(html).toContain('<h1>Что такое ликвидация в крипте</h1>');
    expect(html).toContain('rel="canonical" href="https://{{.Host}}/ru/learn/liquidations/"');
    expect(html).toContain('href="/ru/feed/"');
    expect(html).toContain('href="/app/"');
    expect(html).not.toMatch(/href="\.\.?\//);
    expect(html).not.toContain('<!--page:');
  });

  test('the lists and coins work from the build', async ({ page }) => {
    await fakeBackend(page, { signals: EVENTS() });
    await page.goto('/ru/top/gainers/');
    await expect(page.locator('h1')).toHaveText('Топ растущих монет');
    await page.locator('.si-table a').first().click();
    await expect(page).toHaveURL(/\/ru\/coin\/BTC\/$/);
    await expect(page.locator('#co-chart svg')).toBeVisible();
  });
});

test('the feed says how lively the market is', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/ru/feed/');
  await expect(page.locator('#fd-live')).toHaveText('Рынок оживлён: ×1,4 к обычному часу');
});

test('a measured event tells how wide the hour after is, an unmeasured one does not', async ({ page }) => {
  await fakeBackend(page, { signals: EVENTS() });
  await page.goto('/ru/coin/WIF/');
  await expect(page.locator('#co-hour')).toHaveText('За час после такого события цена в среднем проходит в 1,6 раза больше обычного, вверх или вниз.');
  await page.goto('/ru/coin/ETH/');
  await expect(page.locator('#co-event')).toContainText('$640');
  await expect(page.locator('#co-hour')).toBeHidden();
});
