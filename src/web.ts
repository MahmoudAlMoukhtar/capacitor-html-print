import { WebPlugin } from '@capacitor/core';

import type { HtmlPrintPlugin, PrintResult } from './definitions';

/** Printing needs the native engines; in a browser every call rejects with `UNIMPLEMENTED`. */
export class HtmlPrintWeb extends WebPlugin implements HtmlPrintPlugin {
  async printHtml(): Promise<PrintResult> {
    throw this.unimplemented('HtmlPrint is not available on the web.');
  }

  async printUrl(): Promise<PrintResult> {
    throw this.unimplemented('HtmlPrint is not available on the web.');
  }
}
