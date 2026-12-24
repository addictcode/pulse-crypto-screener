import { expect, test } from '@playwright/test';

import { fakeBackend, ROWS, signal } from './backend';

// the page keeps a full-screen WebGL scene, which a headless browser renders in software
test.describe.configure({ timeout: 90_000 });

test('the landing page shows live numbers and leads to the terminal', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/');
  // generous: the page also starts a WebGL scene, which a headless browser renders in software
  await expect(page.locator('#s-pairs')).toHaveText(String(ROWS.length), { timeout: 20_000 });

  await page.locator('.nav .cta').click();

  await expect(page).toHaveURL(/\/app\/$|\/app\/#/);
  await expect(page.locator('#rows tr[data-sym]')).toHaveCount(ROWS.length);
});

test('the landing page speaks Russian', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/');
  await page.locator('#lang [data-lang="ru"]').click();
  await expect(page.locator('.hero h1')).toContainText(/Смотри, где\s+рынок\s+просыпается/);
  await expect(page.locator('.hero .cta')).toHaveText('Открыть ленту');
  // the Russian twin lives one folder down: its link to the terminal is ../app/
  await expect(page.locator('.nav a[href$="app/"]')).toHaveText('Открыть терминал');
  await expect(page.locator('#proof h2')).toHaveText('Мы проверили сигналы сами.');
});

test('the landing shows the latest events, each leading to its coin', async ({ page }) => {
  await fakeBackend(page, { signals: [signal(7, 'DUMP', 'SOLUSDT', 2.4, -1), signal(6, 'VOLUME', 'WIFUSDT', 5.1, 0, 9)] });
  await page.goto('/');
  const rows = page.locator('#feed-preview .ev-row');
  await expect(rows).toHaveCount(2, { timeout: 20_000 });
  await expect(rows.first()).toContainText('SOL is down 2.4% in 5 min');
  await expect(rows.first().locator('a')).toHaveAttribute('href', '/coin/SOL/#e7');
});

test('scrolling to the screener keeps its words on screen while the planet unrolls', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/');
  // the frame the words sit in; the words themselves are still arriving when it is measured
  const words = page.locator('#screener .unroll-pin');
  await page.locator('#screener').evaluate((el) => window.scrollTo(0, el.getBoundingClientRect().top + window.scrollY + 40));
  const before = (await words.boundingBox())!.y;
  await page.evaluate(() => window.scrollBy(0, window.innerHeight * 0.6));
  // the section is pinned: more than half a screen further on, the frame has not moved
  expect(Math.abs((await words.boundingBox())!.y - before)).toBeLessThan(2);
  await expect(page.locator('#screener .reveal').first()).toHaveClass(/\bin\b/);
});

test('a tape event is called out on the planet', async ({ page }) => {
  // WebGL in a headless browser is software rendering: give it room on a busy CI machine
  test.slow();
  const backend = await fakeBackend(page);
  await page.goto('/');
  await expect(page.locator('#ticker a').first()).toContainText(ROWS[0].symbol.replace('USDT', ''), { timeout: 45_000 });
  // the planet is a separate chunk; wait until it has taken the canvas over
  await expect(page.locator('#planet')).toHaveAttribute('data-engine', /three/, { timeout: 45_000 });
  // labels live for a few seconds, so count them as they are added instead of racing their exit
  await page.evaluate(() => {
    const seen: string[] = [];
    Object.assign(window, { seenLabels: seen });
    new MutationObserver((changes) =>
      changes.forEach((change) => change.addedNodes.forEach((node) => seen.push(node.textContent ?? ''))),
    ).observe(document.getElementById('planet-layer')!, { childList: true });
  });

  const item = (symbol: string, price: number, time: number) => ({ kind: 'PUMP_5M' as const, symbol, time, price, value: 2.8 });
  // the first tape message after connecting is history and is not announced; the next one is news
  backend.push({ type: 'tape', items: [item('XRPUSDT', 1.42, Date.now() - 60_000)] });
  backend.push({ type: 'tape', items: ROWS.slice(0, 3).map((row) => item(row.symbol, row.price, Date.now())) });

  const seen = () => page.evaluate(() => (window as unknown as { seenLabels: string[] }).seenLabels);
  await expect.poll(seen, { timeout: 15_000 }).toHaveLength(3);
  expect((await seen())[0]).toContain(ROWS[0].symbol.replace('USDT', ''));
});

test('a phone can put Pulse on its home screen with a real icon', async ({ page, request }) => {
  await fakeBackend(page);
  for (const path of ['/', '/app/', '/record/']) {
    await page.goto(path);
    const manifest = await page.locator('link[rel="manifest"]').getAttribute('href');
    const touch = await page.locator('link[rel="apple-touch-icon"]').getAttribute('href');
    expect((await request.get(new URL(touch!, page.url()).href)).ok(), `${path} apple-touch-icon`).toBe(true);
    const url = new URL(manifest!, page.url());
    const body = await (await request.get(url.href)).json();
    expect(new URL(body.start_url, url).pathname).toBe('/app/');
    for (const icon of body.icons) expect((await request.get(new URL(icon.src, url).href)).ok(), icon.src).toBe(true);
  }
});

test('the landing polls the summary and leaves the stream to the terminal', async ({ page }) => {
  const summaries: number[] = [];
  page.on('request', (request) => {
    if (request.url().endsWith('/api/summary')) summaries.push(Date.now());
  });
  const backend = await fakeBackend(page);
  await page.goto('/');
  await expect(page.locator('#s-pairs')).toHaveText(String(ROWS.length), { timeout: 20_000 });
  // a second poll five seconds later keeps the numbers going
  await expect.poll(() => summaries.length, { timeout: 15_000 }).toBeGreaterThanOrEqual(2);
  expect(backend.streams()).toBe(0);

  // the terminal still has the full stream
  await page.locator('.nav .cta').click();
  await expect(page.locator('#rows tr[data-sym]')).toHaveCount(ROWS.length);
  expect(backend.streams()).toBe(1);
});

test('a browser saving data gets the still disc instead of the planet', async ({ page }) => {
  await page.addInitScript(() => Object.defineProperty(navigator, 'connection', { value: { saveData: true } }));
  const planets: string[] = [];
  page.on('request', (request) => {
    if (/planet/.test(request.url()) && request.resourceType() === 'script') planets.push(request.url());
  });
  await fakeBackend(page);
  await page.goto('/');
  await expect(page.locator('#s-pairs')).toHaveText(String(ROWS.length), { timeout: 20_000 });
  await expect(page.locator('body')).toHaveClass(/\bstatic\b/);
  expect(planets).toEqual([]);
});

test('the first screen leads to the feed, and the proof gives the real numbers', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/');
  await expect(page.locator('.hero h1')).toContainText(/See where\s+the market\s+wakes up\./);
  await page.locator('.hero .cta').click();
  await expect(page).toHaveURL(/\/feed\/$/);
  await page.goBack();
  const proof = page.locator('#proof');
  await expect(proof.locator('dd')).toHaveText(['60,329', '44–48%', '×1.3–2.4']);
  await expect(proof).toContainText('does not tell you where the price goes');
  await expect(proof.locator('a[href="record/"]')).toBeVisible();
});

test('the landing says how lively the market is, in a word and a number', async ({ page }) => {
  await fakeBackend(page);
  await page.goto('/');
  await expect(page.locator('#s-live')).toHaveText('lively ×1.4', { timeout: 20_000 });
  await page.goto('/ru/');
  await expect(page.locator('#s-live')).toHaveText('оживлённо ×1,4', { timeout: 20_000 });
});
