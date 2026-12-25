// Search engines see what the HTML says before any script runs. This plugin gives the public pages
// (the landing, the record, the game) a Russian twin at /ru/... with the Russian text already in
// the HTML, and links the two with canonical and hreflang. Addresses must be absolute, but the
// domain is known only where the site runs (a tunnel today, a server tomorrow, images built in CI),
// so they are written as https://{{.Host}}/... and Caddy fills the host in as it serves the page
// (the templates directive in Caddyfile). The demo on GitHub Pages is a copy of the real site: it
// is marked noindex instead.
import type { Plugin, ViteDevServer } from 'vite';

import { learnHead, learnPages } from './learn';
import { researchPages, studyLinks } from './research';

/** Pages with a Russian twin, by their path in the build. */
export const LOCALIZED = ['index.html', 'record/index.html', 'play/index.html', 'feed/index.html', 'ask/index.html', 'premium/index.html', 'privacy/index.html', 'coin/index.html', 'top/index.html', 'learn/index.html'];

/**
 * Pages whose words come from the server at the moment they are asked for: /coin/BTC/ is
 * coin/index.html with the coin's part put in by Caddy (httpInclude in the Caddyfile's templates).
 * The value is the backend's path under /api/page/.
 */
const SERVED: Record<string, string> = { 'coin/index.html': 'coin', 'top/index.html': 'top' };

/** One file stands for many addresses of different depth, so its links start at the site's root. */
const ROOTED = [...Object.keys(SERVED), 'learn/index.html'];

/** Not for search engines, whatever the build: what is on sale depends on the server. */
const HIDDEN = ['premium/index.html'];

const HOST = 'https://{{.Host}}';

const unescapeHtml = (s: string) => s.replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'");
const escapeText = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
const escapeAttr = (s: string) => escapeText(s).replace(/"/g, '&quot;');

/** The page's public path: index.html → "", record/index.html → "record/". */
export const pathOf = (file: string) => file.replace(/index\.html$/, '');

/**
 * The HTML with Russian text in place of the English: the same keys the page translates at run
 * time (data-i18n text, data-i18n-html markup, data-i18n-attrs attributes and the title).
 */
export function translateHtml(html: string, dict: Record<string, string>): string {
  const tr = (key: string) => dict[key.trim()];
  let out = html.replace(/<title>([^<]*)<\/title>/, (m, text: string) => (tr(unescapeHtml(text)) ? `<title>${escapeText(tr(unescapeHtml(text))!)}</title>` : m));
  out = out.replace(/(<([a-z0-9]+)\b[^>]*\sdata-i18n(?=[\s>])[^>]*>)([^<]*)(<\/\2>)/g, (m, open: string, _tag: string, text: string, close: string) => {
    const ru = tr(unescapeHtml(text));
    return ru ? `${open}${escapeText(ru)}${close}` : m;
  });
  out = out.replace(/(<([a-z0-9]+)\b[^>]*\sdata-i18n-html[^>]*>)(.*?)(<\/\2>)/g, (m, open: string, _tag: string, inner: string, close: string) => {
    const ru = tr(inner);
    return ru ? `${open}${ru}${close}` : m;
  });
  out = out.replace(/<[a-z0-9]+\b[^>]*\sdata-i18n-attrs="([^"]*)"[^>]*>/g, (tag: string, names: string) => {
    let t = tag;
    for (const name of names.split(',').map((n) => n.trim())) {
      t = t.replace(new RegExp(`(\\s${name}=")([^"]*)(")`), (m, a: string, value: string, b: string) => {
        const ru = tr(unescapeHtml(value));
        return ru ? `${a}${escapeAttr(ru)}${b}` : m;
      });
    }
    return t;
  });
  return out.replace(/<html lang="en"/, '<html lang="ru" data-page-lang="ru"');
}

/**
 * A page moved one folder down (ru/...): links to the pages without a twin (the terminal) and to
 * the build's files go one level up; links between localized pages stay inside /ru/.
 */
export function deeper(html: string): string {
  return html.replace(/(\s(?:href|src)=")(?!\/|#|[a-z]+:)((?:\.\.\/|\.\/)*)(app\/|assets\/|status\/)/g, (_m, attr: string, ups: string, target: string) => `${attr}../${ups.replace(/(?<!\.)\.\//g, '')}${target}`);
}

/** canonical, hreflang and, on the landing, what the site is in schema.org terms. */
export function headTags(file: string, ru: boolean, standalone: boolean): string {
  if (standalone) return '<meta name="robots" content="noindex">';
  // these say it themselves, in the part the server or learn.ts writes, or are not to be found at all
  if (SERVED[file] || HIDDEN.includes(file)) return '';
  const path = pathOf(file);
  const en = `${HOST}/${path}`;
  const rus = `${HOST}/ru/${path}`;
  const tags = [
    `<link rel="canonical" href="${ru ? rus : en}">`,
    `<link rel="alternate" hreflang="en" href="${en}">`,
    `<link rel="alternate" hreflang="ru" href="${rus}">`,
    `<link rel="alternate" hreflang="x-default" href="${en}">`,
    `<meta property="og:url" content="${ru ? rus : en}">`,
    `<meta property="og:locale" content="${ru ? 'ru_RU' : 'en_US'}">`,
  ];
  if (file === 'index.html') {
    const app = {
      '@context': 'https://schema.org',
      '@type': 'WebApplication',
      name: 'Pulse',
      url: ru ? rus : en,
      applicationCategory: 'FinanceApplication',
      operatingSystem: 'Web',
      inLanguage: ru ? 'ru' : 'en',
      isAccessibleForFree: true,
      offers: { '@type': 'Offer', price: '0', priceCurrency: 'USD' },
      description: ru
        ? 'Скринер фьючерсов Binance: пампы, всплески объёма, ликвидации и стены в стакане в момент события. Не прогноз и не финансовый совет.'
        : 'A screener for Binance futures: pumps, volume bursts, liquidations and order book walls as they happen. Not a forecast, not financial advice.',
    };
    tags.push(`<script type="application/ld+json">${JSON.stringify(app)}</script>`);
  }
  return tags.join('\n');
}

/** Where the language switch of a page leads: its twin, relative to the page itself. */
export function twinOf(file: string, ru: boolean): string {
  const depth = file.split('/').length - 1;
  return ru ? `${'../'.repeat(depth + 1)}${pathOf(file)}` : `${'../'.repeat(depth)}ru/${pathOf(file)}`;
}

function decorate(html: string, file: string, ru: boolean, standalone: boolean): string {
  return html
    .replace('</head>', `${headTags(file, ru, standalone)}\n</head>`)
    .replace(/(<[^>]*\sid="lang")/, `$1 data-twin="${twinOf(file, ru)}"`);
}

/** `../feed/` on /ru/coin/ becomes /ru/feed/: right at any depth. */
export function rooted(html: string, file: string, ru: boolean): string {
  const from = `https://pulse/${ru ? 'ru/' : ''}${pathOf(file)}`;
  return html.replace(/(\shref=")(\.\.?\/[^"]*)(")/g, (_m, open: string, link: string, close: string) => {
    const url = new URL(link, from);
    return `${open}${url.pathname}${url.search}${url.hash}${close}`;
  });
}

const HEAD = /<!--page:head-->[\s\S]*?<!--\/page:head-->/;
const slot = (part: string) => `<!--page:${part}-->`;

/**
 * The directives Caddy runs as it serves the page. An address that names nothing gives an empty
 * part, and the page becomes a real 404 instead of an empty page a search engine would keep.
 */
export function served(html: string, file: string, ru: boolean): string {
  const kind = SERVED[file];
  const ask = (part: string) => `httpInclude (printf "/api/page/${kind}/%s?part=${part}&lang=${ru ? 'ru' : 'en'}" $name)`;
  return `{{$name := .Req.URL.Query.Get "b" | urlquery}}{{$head := ${ask('head')}}}{{if not $head}}{{httpError 404}}{{end}}${html
    .replace(HEAD, '{{$head}}')
    .replace(slot('hero'), `{{${ask('hero')}}}`)
    .replace(slot('body'), `{{${ask('body')}}}`)}`;
}

/** The page as the dev server and `vite preview` give it: no server part, the script asks for it. */
const unserved = (html: string) => html.replace(/\{\{[^}]*\}\}/g, '');

/** Every page of /learn/ and /research/ in one language, from the finished shell of that language. */
export function articles(shell: string, ru: boolean, standalone: boolean): Array<{ file: string; html: string }> {
  return [...learnPages(ru), ...researchPages(ru)].map((page) => ({
    file: page.file,
    html: rooted(shell, 'learn/index.html', ru)
      .replace(headTags('learn/index.html', ru, standalone), headTags(page.file, ru, standalone))
      .replace(HEAD, () => learnHead(page))
      .replace(slot('body'), () => (page.file === 'learn/index.html' ? `${page.body}\n${studyLinks(ru)}` : page.body)),
  }));
}

/** Which file answers an address of a served page or an article, and for which language. */
export function shellOf(path: string): { file: string; ru: boolean; article?: string } | null {
  const m = /^(\/ru)?\/(coin|top|learn|research)\/(?:([^/]+)\/?)?$/.exec(path);
  if (!m || m[3]?.includes('.')) return null;
  const ru = Boolean(m[1]);
  if (m[2] === 'learn' || m[2] === 'research') return { file: 'learn/index.html', ru, article: m[3] ? `${m[2]}/${m[3]}/index.html` : `${m[2]}/index.html` };
  return m[3] ? { file: `${m[2]}/index.html`, ru } : null;
}

/** The Russian page from the finished English one. */
export function russianTwin(english: string, file: string, dict: Record<string, string>, standalone: boolean): string {
  return deeper(translateHtml(english, dict))
    .replace(headTags(file, false, standalone), headTags(file, true, standalone))
    .replace(`data-twin="${twinOf(file, false)}"`, `data-twin="${twinOf(file, true)}"`);
}

/**
 * The Russian dictionary is loaded on demand (i18n.ts), so an English visitor never downloads it;
 * a Russian twin asks for it at once, alongside its own script, instead of one round trip later.
 */
function preloadRussian(html: string, bundle: Record<string, { type: string; facadeModuleId?: string | null; fileName: string }>): string {
  const chunk = Object.values(bundle).find((c) => c.type === 'chunk' && c.facadeModuleId?.endsWith('/locale-ru.ts'));
  const script = html.match(/<script type="module" crossorigin src="([^"]*?)assets\//);
  if (!chunk || !script) return html;
  return html.replace(script[0], `<link rel="modulepreload" crossorigin href="${script[1]}${chunk.fileName}">\n    ${script[0]}`);
}

export function seoPages(dict: Record<string, string>, standalone: boolean): Plugin {
  const fileOf = (path: string) => (path.replace(/^\//, '') || 'index.html').replace(/\/$/, '/index.html');
  return {
    name: 'pulse-seo',
    transformIndexHtml: {
      order: 'post',
      handler(html, ctx) {
        const file = fileOf(ctx.path);
        return LOCALIZED.includes(file) ? decorate(html, file, false, standalone) : html;
      },
    },
    // the build: a Russian twin of each localized page next to the English one, written after
    // Vite has written the English pages (they are not in the bundle any earlier)
    async writeBundle(options, bundle) {
      const { mkdir, readFile, rm, writeFile } = await import('node:fs/promises');
      const { dirname, join } = await import('node:path');
      const dir = options.dir!;
      // the demo is not the site: nothing to list for search engines there
      if (standalone) await import('node:fs/promises').then((fs) => fs.rm(join(dir, 'sitemap.xml'), { force: true }));
      for (const file of LOCALIZED) {
        let english: string;
        try {
          english = await readFile(join(dir, file), 'utf8');
        } catch {
          continue;
        }
        const write = async (path: string, html: string) => {
          await mkdir(dirname(join(dir, path)), { recursive: true });
          await writeFile(join(dir, path), html);
        };
        const russian = preloadRussian(russianTwin(english, file, dict, standalone), bundle);
        // the demo has no server behind it: no lists, no articles, no answers, nothing on sale, nothing stored
        if (standalone && file !== 'coin/index.html' && (ROOTED.includes(file) || HIDDEN.includes(file) || file === 'ask/index.html' || file === 'privacy/index.html')) {
          await rm(join(dir, file), { force: true });
          continue;
        }
        if (standalone || !ROOTED.includes(file)) {
          await write(join('ru', file), russian);
        } else if (file === 'learn/index.html') {
          for (const page of articles(english, false, standalone)) await write(page.file, page.html);
          for (const page of articles(russian, true, standalone)) await write(join('ru', page.file), page.html);
        } else {
          await write(file, served(rooted(english, file, false), file, false));
          await write(join('ru', file), served(rooted(russian, file, true), file, true));
        }
      }
    },
    // `vite preview` stands in for Caddy: the same addresses, without the server's part
    configurePreviewServer(server) {
      server.middlewares.use(async (req, res, next) => {
        const shell = shellOf(req.url?.split('?')[0] ?? '');
        if (!shell || shell.article) return next();
        const { readFile } = await import('node:fs/promises');
        const { join, resolve } = await import('node:path');
        try {
          const html = await readFile(join(resolve(server.config.root, server.config.build.outDir), shell.ru ? 'ru' : '', shell.file), 'utf8');
          res.setHeader('Content-Type', 'text/html');
          res.end(unserved(html));
        } catch {
          next();
        }
      });
    },
    // the dev server: /ru/... is the English page translated on the fly
    configureServer(server: ViteDevServer) {
      server.middlewares.use(async (req, res, next) => {
        const url = req.url?.split('?')[0] ?? '';
        const shell = shellOf(url);
        if (!shell && !url.startsWith('/ru/')) return next();
        const file = shell?.file ?? fileOf(url.slice(3));
        const ru = shell?.ru ?? true;
        if (!LOCALIZED.includes(file)) return next();
        const { readFile } = await import('node:fs/promises');
        try {
          const source = await readFile(new URL(file, `file://${server.config.root}/`), 'utf8');
          const english = await server.transformIndexHtml(`/${pathOf(file)}`, source);
          const page = ru ? russianTwin(english, file, dict, standalone) : english;
          const html = !shell ? page : shell.article ? articles(page, ru, standalone).find((a) => a.file === shell.article)?.html : rooted(page, file, ru);
          if (!html) return next();
          res.setHeader('Content-Type', 'text/html');
          res.end(html);
        } catch {
          next();
        }
      });
    },
  };
}
