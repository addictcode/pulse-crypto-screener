import './learn.css';
import { t } from './i18n';
import { boot } from './simple';
import { loadTelegramTargets, telegramAnchor } from './telegram';

// The article is in the HTML already (web/learn.ts writes it at build time).
await boot('learn');

// one thing to do after reading: follow the market in the bot, or, while there is no bot, look at it here
const act = document.getElementById('le-act');
const bot = act && (await loadTelegramTargets()).find((target) => target.kind === 'bot');
if (act && bot) act.replaceWith(telegramAnchor(bot, 'si-btn', t('Follow the market in the bot')));
