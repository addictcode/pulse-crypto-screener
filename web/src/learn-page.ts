import { boot } from './simple';

// The article is in the HTML already (web/learn.ts writes it at build time).
await boot('learn');
