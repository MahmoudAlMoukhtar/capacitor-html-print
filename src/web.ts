import { WebPlugin } from '@capacitor/core';

import type { HtmlPrintPlugin } from './definitions';

export class HtmlPrintWeb extends WebPlugin implements HtmlPrintPlugin {
  async echo(options: { value: string }): Promise<{ value: string }> {
    console.log('ECHO', options);
    return options;
  }
}
