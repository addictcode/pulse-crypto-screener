import { boot, otherLanguage, serverPart, whileVisible } from './simple';
import { t } from './i18n';
import { speakNumbers } from './plain-number';

await boot('top');

// The list is the server's HTML (dev.pulse.page.PageService), put into the page before it is sent.
// Here it is only asked for again, so the numbers stay live.
const box = document.getElementById('top-body')!;
const list = /\/top\/([a-z]+)\/?$/.exec(location.pathname)?.[1] ?? 'gainers';
let first = true;

/** On a phone the row of lists slides: the open one is brought into it, once. */
function dress(slid = -1) {
  speakNumbers(box);
  const tabs = box.querySelector<HTMLElement>('.si-lists');
  const open = tabs?.querySelector<HTMLElement>('[aria-current]');
  if (!tabs || !open) return;
  tabs.scrollLeft = slid >= 0 ? slid : open.offsetLeft - (tabs.clientWidth - open.offsetWidth) / 2;
}
dress();

whileVisible(15_000, () => {
  const fresh = first && !otherLanguage() && Boolean(box.firstElementChild);
  first = false;
  // someone is on a link of the table with the keyboard: do not take it from under them
  if (fresh || box.contains(document.activeElement)) return;
  serverPart(`top/${list}`, 'body')
    .then((html) => {
      const slid = box.querySelector('.si-lists')?.scrollLeft;
      box.innerHTML = html;
      dress(slid);
    })
    .catch(() => {
      if (!box.firstElementChild) box.textContent = t('Pulse is not answering. It will try again by itself.');
    });
});
