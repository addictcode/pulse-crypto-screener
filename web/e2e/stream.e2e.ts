import { expect, test } from '@playwright/test';

import { fakeBackend } from './backend';

test('a full server is not knocked on twice a second', async ({ page }) => {
  await fakeBackend(page);
  let attempts = 0;
  // the server at its client limit: it accepts the socket, then closes it with 1013 before any data
  await page.routeWebSocket(/\/ws\/market$/, (ws) => {
    attempts++;
    ws.close({ code: 1013, reason: 'too many clients' });
  });
  await page.goto('/app/#screener');
  await expect(page.locator('#st-conn')).not.toHaveText('Connected');
  await page.waitForTimeout(4_000);
  // the old client reset its pause on open and came back every half second: 4 times here
  expect(attempts).toBeLessThanOrEqual(2);
});

test('the terminal tells the server which pairs are on screen, and tells a new connection again', async ({ page }) => {
  const backend = await fakeBackend(page);
  await page.goto('/app/#screener:BTCUSDT');
  await expect(page.locator('#rows tr[data-sym]').first()).toBeAttached();
  await expect.poll(() => backend.watched.at(-1)).toContain('BTCUSDT');
  const said = backend.watched.length;

  // nothing on screen has changed: nothing to say
  await page.waitForTimeout(1_500);
  expect(backend.watched.length).toBe(said);

  await page.reload();
  await expect.poll(() => backend.watched.length).toBeGreaterThan(said);
});
