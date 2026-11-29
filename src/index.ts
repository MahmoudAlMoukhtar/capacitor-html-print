import { registerPlugin } from '@capacitor/core';

import type { HtmlPrintPlugin } from './definitions';

const HtmlPrint = registerPlugin<HtmlPrintPlugin>('HtmlPrint', {
  web: () => import('./web').then((m) => new m.HtmlPrintWeb()),
});

export * from './definitions';
export { HtmlPrint };
