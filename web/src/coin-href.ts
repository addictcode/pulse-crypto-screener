import { STANDALONE } from './api';
import { base } from './format';

/** Where the site starts, seen from this page: the demo lives in a folder, so its links are relative. */
const UP = document.body.classList.contains('landing') ? '' : '../';

/** A coin's page: an address of its own on the server, a parameter in the demo. `id` opens it on that event. */
export function coinHref(symbol: string, id: number | null = null): string {
  const name = encodeURIComponent(base(symbol));
  const event = id === null ? '' : `#e${id}`;
  return STANDALONE ? `${UP}coin/?s=${name}${event}` : `${document.documentElement.dataset.pageLang === 'ru' ? '/ru' : ''}/coin/${name}/${event}`;
}
