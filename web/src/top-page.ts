import { boot, otherLanguage, serverPart, whileVisible } from './simple';
import { t } from './i18n';

await boot('top');

// The list is the server's HTML (dev.pulse.page.PageService), put into the page before it is sent.
// Here it is only asked for again, so the numbers stay live.
const box = document.getElementById('top-body')!;
const list = /\/top\/([a-z]+)\/?$/.exec(location.pathname)?.[1] ?? 'gainers';
let first = true;

whileVisible(15_000, () => {
  const fresh = first && !otherLanguage() && Boolean(box.firstElementChild);
  first = false;
  // someone is on a link of the table with the keyboard: do not take it from under them
  if (fresh || box.contains(document.activeElement)) return;
  serverPart(`top/${list}`, 'body')
    .then((html) => (box.innerHTML = html))
    .catch(() => {
      if (!box.firstElementChild) box.textContent = t('Pulse is not answering. It will try again by itself.');
    });
});
