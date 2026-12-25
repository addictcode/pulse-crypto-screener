import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { ARCHIVE } from './record-math';
import { NUMBERS, STUDIES, researchPages, type Interval } from '../research';

const report = (name: string) => readFileSync(join(import.meta.dirname, '../../research', name), 'utf8').replace(/\u2212/g, '-');
const signals = report('signals-2026-10.md');
const liveness = report('oi-funding-2026-11.md');

/** The cells of a table's row: its first cells begin with these words. */
const row = (text: string, ...start: string[]) => {
  const line = text.split('\n').find((l) => {
    const cells = l.split('|').map((c) => c.trim().replace(/\*/g, ''));
    return start.every((s, i) => cells[i + 1]?.startsWith(s));
  });
  expect(line, start.join(' ')).toBeDefined();
  return line!.split('|').map((c) => c.trim()).slice(1, -1);
};
const interval = (cell: string): Interval => [...cell.matchAll(/[+-]?\d+\.\d+/g)].map((m) => Number(m[0])) as Interval;

describe('the studies', () => {
  it('show the numbers of the reports, not their own', () => {
    expect(signals).toContain(`Сигналов после кулдаунов: ${NUMBERS.signals}`);
    for (const r of NUMBERS.after) {
      const cells = row(signals, r.key, 'проверочная');
      expect(Number(cells[2]), r.key).toBe(r.n);
      expect(interval(cells[5]), r.key).toEqual(r.move);
      expect(cells[6]).toBe(`${r.share}%`);
    }
    for (const f of NUMBERS.filters) {
      const part = signals.slice(signals.indexOf(`### ${f.key}.`));
      expect(interval(row(part, 'обучающая', 'разница')[5]), f.key).toEqual(f.first);
      expect(interval(row(part, 'проверочная', 'разница')[5]), f.key).toEqual(f.second);
    }
    const spread = liveness.slice(liveness.indexOf('## Размах'));
    for (const r of NUMBERS.livelier) {
      const cells = row(spread, r.key, 'проверочная');
      expect(Number(cells[2]), r.key).toBe(r.n);
      expect(interval(cells[3]), r.key).toEqual(r.times);
      expect(cells[4]).toBe(`${r.share}%`);
    }
    expect(liveness).toContain('63032');
    expect(liveness).toContain('×2.07');
  });

  it('and so does the archive column of the record page', () => {
    for (const a of ARCHIVE) {
      const cells = row(a.type === 'OPEN_INTEREST' || a.type === 'FUNDING' ? liveness : signals, a.type, 'проверочная');
      expect([Number(cells[2]), cells[cells.length - 1]], a.type).toEqual([a.n, `${Math.round(a.share * 100)}%`]);
    }
  });

  it('say the same in both languages, without long dashes or promises', () => {
    const shape = (p: string) => (p.startsWith('- ') ? p.split(' | ').length : p.startsWith('@') ? p : p.slice(0, 2) === '##');
    for (const s of STUDIES) {
      expect(s.en.text.map(shape), s.slug).toEqual(s.ru.text.map(shape));
      expect(JSON.stringify(s)).not.toMatch(/—|вырастет|упадёт|гарант|guarante/);
    }
  });

  it('draw every mark inside its chart', () => {
    for (const ru of [false, true]) {
      const pages = researchPages(ru);
      expect(pages.map((p) => p.file)).toEqual(['research/index.html', ...STUDIES.map((s) => `research/${s.slug}/index.html`)]);
      const html = pages.map((p) => p.body).join('');
      expect(html.match(/<figure/g)).toHaveLength(5);
      expect(html).not.toMatch(/NaN|undefined|width:-/);
      for (const m of html.matchAll(/left:([\d.]+)%;width:([\d.]+)%/g)) expect(Number(m[1]) + Number(m[2])).toBeLessThanOrEqual(100.1);
    }
  });
});
