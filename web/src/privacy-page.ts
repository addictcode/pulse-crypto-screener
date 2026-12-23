import { extend, lang } from './i18n';
import { boot } from './simple';

if (lang === 'ru') extend({ ru: (await import('./locale-privacy')).PRIVACY });
await boot(null);
