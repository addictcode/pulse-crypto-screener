import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { ARTICLES, learnPages } from '../learn';
import { researchPages } from '../research';
import { articles, headTags, LOCALIZED, rooted, served, shellOf } from '../seo';

const root = join(import.meta.dirname, '..');

describe('pages the server fills in', () => {
  it('become a template that asks for its parts and answers 404 without them', () => {
    const html = served('<!--page:head--><title>x</title><!--/page:head--><div><!--page:hero--></div><!--page:body-->', 'coin/index.html', true);
    expect(html).toContain('{{if not $head}}{{httpError 404}}{{end}}');
    expect(html).toContain('/api/page/coin/%s?part=hero&lang=ru');
    expect(html).not.toContain('<title>x');
    expect(html).not.toContain('<!--page');
  });

  it('have links that hold at any depth', () => {
    expect(rooted('<a href="../feed/"><a href="../../app/#x"><a href="/a/"><a href="#b">', 'coin/index.html', true)).toBe('<a href="/ru/feed/"><a href="/app/#x"><a href="/a/"><a href="#b">');
    expect(rooted('<a href="../feed/">', 'coin/index.html', false)).toBe('<a href="/feed/">');
  });

  it('are found by their address', () => {
    expect(shellOf('/coin/BTC/')).toEqual({ file: 'coin/index.html', ru: false });
    expect(shellOf('/ru/top/funding')).toEqual({ file: 'top/index.html', ru: true });
    expect(shellOf('/ru/learn/pumps/')).toEqual({ file: 'learn/index.html', ru: true, article: 'learn/pumps/index.html' });
    expect(shellOf('/research/signals/')).toEqual({ file: 'learn/index.html', ru: false, article: 'research/signals/index.html' });
    expect(shellOf('/coin/')).toBeNull();
    expect(shellOf('/app/')).toBeNull();
  });
});

describe('the articles', () => {
  it('carry their own title, address and text', () => {
    const shell = `<head><!--page:head--><title>Pulse</title><!--/page:head-->\n${headTags('learn/index.html', true, false)}\n</head><main><!--page:body--></main>`;
    const page = articles(shell, true, false).find((a) => a.file === 'learn/funding/index.html')!;
    expect(page.html).toContain('<title>Что такое фандинг | Pulse</title>');
    expect(page.html).toContain('/ru/learn/funding/">');
    expect(page.html).not.toContain('<!--page');
  });

  it('say the same in both languages, without long dashes or promises', () => {
    for (const a of ARTICLES) {
      expect(a.en.text.map((p) => p.slice(0, 2) === '##'), a.slug).toEqual(a.ru.text.map((p) => p.slice(0, 2) === '##'));
      expect(JSON.stringify(a.ru)).not.toMatch(/—|вырастет|упадёт|гарант/);
    }
    expect(learnPages(false)).toHaveLength(ARTICLES.length + 1);
  });

  it('and every public page are in the sitemap', () => {
    const sitemap = readFileSync(join(root, 'public/sitemap.xml'), 'utf8');
    const files = [...LOCALIZED.filter((f) => !/^(coin|top|premium)\//.test(f)), ...learnPages(false).map((p) => p.file), ...researchPages(false).map((p) => p.file)];
    for (const file of files) for (const lang of ['', 'ru/']) expect(sitemap).toContain(`<loc>https://{{.Host}}/${lang}${file.replace('index.html', '')}</loc>`);
  });
});
