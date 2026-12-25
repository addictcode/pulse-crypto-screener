import { expect, test, type Page } from '@playwright/test';

import { fakeBackend, ROWS, signal } from './backend';

// What a page says when there is nothing to show, when the server is silent, and when a name or a
// price is unusually long: the cases a calm run on ordinary data never reaches.

const russian = (page: Page) => page.addInitScript(() => localStorage.setItem('pulse.lang', '"ru"'));

test('numbers on the simple pages follow the Russian format', async ({ page }) => {
  await fakeBackend(page, { signals: [signal(1, 'LIQUIDATIONS', 'WIFUSDT', 15_100_000, -1), signal(2, 'PUMP', 'SOLUSDT', 5.6, 1)] });
  await russian(page);
  await page.goto('/ru/feed/');
  const list = page.locator('.ev-list');
  await expect(list).toContainText('5,6%');
  await expect(list).toContainText('$15,1 млн');
  await expect(list).not.toContainText('$15.1M');

  await page.goto('/ru/coin/BTC/');
  await expect(page.locator('#co-price')).toHaveText(/^83\s000,0$/);
});

test('without the server the landing shows no number instead of a zero', async ({ page }) => {
  await fakeBackend(page);
  await page.route('**/api/summary', (route) => route.fulfill({ status: 502 }));
  await page.goto('/');
  await page.waitForTimeout(1_500);
  await expect(page.locator('#s-pairs')).toHaveText('–');
  await expect(page.locator('#s-liq')).toHaveText('–');
});

test('a coin page says that the server is silent instead of loading for ever', async ({ page }) => {
  await fakeBackend(page);
  await page.route('**/api/coin?**', (route) => route.fulfill({ status: 502 }));
  await page.goto('/coin/WIF/');
  await expect(page.locator('#co-event')).toHaveText('Pulse is not answering. It will try again by itself.');
});

test('the record without signals says so in words', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/record/');
  await expect(page.locator('.rec-table .mini').first()).toHaveClass(/none/);
  await expect(page.locator('.rec-table .mini thead').first()).toBeHidden();
});

test.describe('on a phone', () => {
  test.use({ viewport: { width: 360, height: 800 }, hasTouch: true });

  test("the terminal's live feed says when the data is old", async ({ page }) => {
    await fakeBackend(page, { feedAge: 120_000 });
    await page.addInitScript(() => localStorage.removeItem('pulse.welcomed'));
    await page.goto('/app/');
    await expect(page.locator('body')).toHaveAttribute('data-phone', 'feed');
    await expect(page.locator('.stale-banner')).toBeVisible({ timeout: 10_000 });
  });

  test('a long ticker with a tiny price fits the terminal', async ({ page }) => {
    const backend = await fakeBackend(page);
    await page.goto('/app/#screener:BTCUSDT');
    await expect(page.locator('#ins-sym')).toHaveText('BTC');
    backend.push({ type: 'snapshot', ts: Date.now(), rows: [{ ...ROWS[0], symbol: '1000000MOGUSDT', price: 0.00000712 }, ...ROWS.slice(1)], liquidations: [] });
    await page.locator('#rows tr[data-sym="1000000MOGUSDT"]').click();
    await expect(page.locator('#ins-sym')).toHaveText('1000000MOG');
    for (const id of ['#ins-price', '#ins-chg']) {
      const box = (await page.locator(id).boundingBox())!;
      expect(box.x + box.width, id).toBeLessThanOrEqual(360);
    }
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(360);
  });

  test('the button that follows a coin covers only its own height', async ({ page }) => {
    await fakeBackend(page);
    await page.goto('/coin/WIF/');
    const button = (await page.locator('#co-follow').boundingBox())!;
    const bar = (await page.locator('.co-follow').boundingBox())!;
    expect(bar.height).toBeLessThanOrEqual(button.height + 32);
  });

  test('the open list is on the screen, also when it is the last one', async ({ page }) => {
    await fakeBackend(page);
    const names = ['gainers', 'losers', 'funding', 'liquidations'];
    await page.route('**/api/page/top/**', (route) =>
      route.fulfill({
        contentType: 'text/html',
        body: `<h1>Lists</h1><p class="si-lists">${names.map((n) => `<a href="/top/${n}/"${n === 'liquidations' ? ' aria-current="page"' : ''}>The list of ${n}</a>`).join('')}</p>`,
      }),
    );
    await page.goto('/top/liquidations/');
    await expect
      .poll(async () => {
        const box = await page.locator('.si-lists [aria-current]').boundingBox();
        return box !== null && box.x >= 0 && box.x + box.width <= 360;
      })
      .toBe(true);
  });
});

test.describe('the headers', () => {
  for (const path of ['/play/', '/record/', '/status/']) {
    test(`every link in the header of ${path} leads somewhere`, async ({ page }) => {
      await fakeBackend(page);
      await page.goto(path);
      const hrefs = await page.locator('header a[href]').evaluateAll((links) => links.map((a) => (a as HTMLAnchorElement).pathname + (a as HTMLAnchorElement).hash));
      expect(hrefs.length).toBeGreaterThan(2);
      for (const href of hrefs) expect(href).toMatch(/^\/(app\/|feed\/|play\/|record\/)?$/);
    });
  }
});

test('the market map cuts no name', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const backend = await fakeBackend(page);
  await page.goto('/app/#heatmap:BTCUSDT');
  const rows = Array.from({ length: 80 }, (_, i) => ({ ...ROWS[0], symbol: i ? `LONGNAME${i}USDT` : 'BTCUSDT', vol24h: 9e9 / (i + 1) }));
  backend.push({ type: 'snapshot', ts: Date.now(), rows, liquidations: [] });
  await expect(page.locator('.tile')).toHaveCount(80);
  const cut = await page.locator('.tile b').evaluateAll((names) =>
    names.filter((b) => {
      const name = b.getBoundingClientRect();
      const tile = b.parentElement!.getBoundingClientRect();
      return name.width > 0 && (name.left < tile.left || name.right > tile.right);
    }).length,
  );
  expect(cut).toBe(0);
});
