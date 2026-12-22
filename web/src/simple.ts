// first: listens for errors before the rest of the page runs
import './client-errors';
import '@fontsource-variable/unbounded';
import '@fontsource-variable/onest';
import './theme.css';
import './simple.css';

import { siteLinks, STANDALONE } from './api';
import { extend, lang, localize, mountLangSwitch } from './i18n';
import { hit, type FunnelPage } from './visit';

// What the simple pages share: the feed, a coin, the lists, the articles and premium.

/** Their words are a file of their own, loaded only by those who read Russian. */
export async function boot(page: FunnelPage | null) {
  if (lang === 'ru') extend({ ru: (await import('./locale-simple')).SIMPLE });
  localize();
  if (page) hit(page);
  const languages = document.getElementById('lang')!;
  // one file serves every coin, so only the address knows where its other language is
  if (!STANDALONE) languages.dataset.twin = location.pathname.startsWith('/ru/') ? location.pathname.slice(3) : `/ru${location.pathname}`;
  mountLangSwitch(languages);
  const premium = document.getElementById('premium-link');
  if (premium) void siteLinks().then((links) => (premium.hidden = !links.premium)).catch(() => undefined);
}

/** Whether the server wrote its part of the page in a language other than the one being read. */
export const otherLanguage = () => (document.documentElement.dataset.pageLang === 'ru' ? 'ru' : 'en') !== lang;

/** A part of the page as the server writes it (dev.pulse.page.PageController). */
export async function serverPart(path: string, part: 'hero' | 'body'): Promise<string> {
  const response = await fetch(`/api/page/${path}?part=${part}&lang=${lang === 'ru' ? 'ru' : 'en'}`);
  if (!response.ok || response.status === 204) throw new Error(`HTTP ${response.status}`);
  return response.text();
}

/** Runs now and then again every `ms` while someone is looking, and at once when they come back. */
export function whileVisible(ms: number, run: () => void) {
  run();
  setInterval(() => {
    if (!document.hidden) run();
  }, ms);
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) run();
  });
}
