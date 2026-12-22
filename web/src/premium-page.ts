import { boot } from './simple';
import { premiumOffer, siteLinks } from './api';
import { lang, t } from './i18n';
import { hit } from './visit';

await boot(null);

const $ = (id: string) => document.getElementById(id)!;

/** The price and the list are the server's settings: this page has no words of its own about either. */
async function show() {
  const [offer, links] = await Promise.all([premiumOffer(), siteLinks()]);
  if (!offer.enabled || !links.bot) {
    $('pr-state').textContent = t('Premium is not on sale. Everything Pulse has now is free, and stays free.');
    return;
  }
  $('pr-state').textContent = t('Everything that is free stays free. Premium adds to it.');
  const list = $('pr-perks');
  list.replaceChildren(...(lang === 'ru' ? offer.perksRu : offer.perksEn).map((perk) => Object.assign(document.createElement('li'), { textContent: perk })));
  $('pr-price').textContent = t('{stars} Telegram Stars for {days} days', { stars: offer.stars, days: offer.days });
  const buy = $('pr-buy') as HTMLAnchorElement;
  buy.href = `https://t.me/${encodeURIComponent(links.bot)}?start=premium`;
  buy.addEventListener('click', () => hit('bot-click'));
  $('pr-offer').hidden = false;
}

show().catch(() => ($('pr-state').textContent = t('Pulse is not answering. Reload the page in a minute.')));
