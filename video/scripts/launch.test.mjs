// node --test: the fourteen videos of the launch (scripts/launch.mjs).
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

import { DAYS, launch, sheet } from './launch.mjs';

const rows = launch();

test('fourteen days as docs/LAUNCH.md has them: the series on 1, 4 and 9, a guess on 6', () => {
  assert.equal(rows.length, 14);
  assert.deepEqual(rows.filter((r) => r.part).map((r) => [r.day, r.part]), [[1, 1], [4, 2], [9, 3]]);
  assert.equal(DAYS[5].template, 'guess');
  const doc = readFileSync(new URL('../../docs/LAUNCH.md', import.meta.url), 'utf8');
  for (const [day, words] of [[1, 'часть 1'], [4, 'Часть 2'], [6, 'угадай'], [9, 'Часть 3'], [13, 'Повтори']]) assert.match(doc, new RegExp(`\\*\\*${day}, .*${words}`));
});

test('no event is shown twice and no format two days running', () => {
  const events = rows.flatMap((r) => r.events ?? []);
  assert.equal(new Set(events).size, events.length);
  rows.slice(1).forEach((r, i) => assert.ok(!r.template || r.template !== rows[i].template, `day ${r.day}`));
});

test('the sheet has a hook and a post for every day, says it is not advice, and names no coin', () => {
  const text = sheet(rows);
  assert.equal(text.match(/Не финансовый совет/g).length, 14);
  assert.doesNotMatch(text, /—|undefined|USDT/);
  for (const coin of rows.flatMap((r) => r.events ?? []).map((id) => id.split(/[^A-Za-z0-9]/)[0]).filter((c) => c.length > 3)) assert.ok(!text.includes(coin.toUpperCase()), coin);
});
