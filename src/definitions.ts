/**
 * Prints HTML documents and web pages through the system print dialog, without leaving the app.
 *
 * Each call lays the content out in an offscreen web view, runs the prepare steps described on
 * {@link PrintOptions}, and opens the print dialog (iOS: the print sheet) over the app. The promise
 * settles when the dialog closes. Only one print runs at a time.
 *
 * When a print cannot be made, the promise rejects with an error whose `code` is one of
 * {@link HtmlPrintErrorCode}. On the web every call rejects with Capacitor's `UNIMPLEMENTED`.
 */
export interface HtmlPrintPlugin {
  /**
   * Prints an HTML document.
   */
  printHtml(options: PrintHtmlOptions): Promise<PrintResult>;

  /**
   * Prints the web page at `url`. A URL that serves a PDF prints the PDF itself.
   */
  printUrl(options: PrintUrlOptions): Promise<PrintResult>;
}

export interface PrintOptions {
  /**
   * Name of the print job, shown in the printer queue and used as the file name of a saved PDF.
   *
   * @default the app's name
   */
  jobName?: string;

  /**
   * Paper the print dialog starts on. The user can still choose another one in the dialog.
   *
   * @default the printer's or the region's default
   */
  paper?: 'a4' | 'letter';

  /**
   * Longest wait, in milliseconds, for the content to be ready to print: loading, the prepare
   * script, images and a PDF download all count. Past it the call rejects with `TIMEOUT`. Opening
   * the print dialog itself is not counted; a dialog that does not open rejects with
   * `DIALOG_FAILED`.
   *
   * @default 30000
   */
  timeout?: number;

  /**
   * Overlay shown over the app while the content loads. It also takes every tap, so the user
   * cannot start a second print. `false` shows nothing.
   *
   * @default a spinner on a dimmed backdrop
   */
  loader?: LoaderOptions | false;

  /**
   * JavaScript run in the page after it loads and before it prints, as the body of an async
   * function: it may `await`. Use it to wait for content the page renders late, or to adjust the
   * page for print. If it throws or cannot be parsed, the call rejects with `PREPARE_FAILED`.
   */
  prepareScript?: string;

  /**
   * Rewrites `http:` image addresses to `https:` before printing, for apps whose web views block
   * cleartext traffic.
   *
   * @default false
   */
  upgradeInsecureImages?: boolean;

  /**
   * Longest wait, in milliseconds, for the page's images to load and decode before printing.
   * Images still missing then print as they are. `0` skips the wait.
   *
   * @default 10000
   */
  imageTimeout?: number;

  /**
   * Rejects with `EMPTY_PAGE` instead of printing a page that has no text, images, SVG, canvas,
   * video or embedded content, such as the empty body of an HTTP 204 response.
   *
   * @default true
   */
  rejectEmptyPage?: boolean;
}

export interface LoaderOptions {
  /**
   * Image from the app's web assets, relative to the web root (for example `assets/loader.gif`).
   * An animated GIF plays. Without an image, or when it cannot be read, a spinner shows.
   */
  image?: string;

  /**
   * Size of the image's longer side, in dp (Android) or points (iOS).
   *
   * @default 96
   */
  size?: number;

  /**
   * Backdrop color as `#RRGGBB` or `#RRGGBBAA`.
   *
   * @default '#0000004D'
   */
  backdropColor?: string;
}

export interface PrintHtmlOptions extends PrintOptions {
  /**
   * The HTML document to print.
   */
  html: string;

  /**
   * An `http` or `https` URL that the document's relative links resolve against. Without it the
   * document must be self-contained (absolute URLs or data URIs).
   */
  baseUrl?: string;
}

export interface PrintUrlOptions extends PrintOptions {
  /**
   * `http` or `https` URL of the page or PDF to print.
   */
  url: string;

  /**
   * HTTP headers sent with the request for `url`, and with the download of a PDF it serves when
   * that download has the same origin (scheme, host and port) as `url`: after a redirect to another
   * origin they are left out. The page's own sub-requests (images, scripts) do not carry them.
   */
  headers?: Record<string, string>;
}

export interface PrintResult {
  /**
   * `true` when the user sent the print job. `false` when they closed the dialog without
   * printing, or (Android) pressed Back or left the app while the content was loading.
   */
  completed: boolean;
}

/**
 * The `code` of a rejected call.
 *
 * - `BUSY`: another print is in progress.
 * - `INVALID_ARGUMENT`: an option is missing or invalid; the message says which.
 * - `UNAVAILABLE`: there is no app view to print from, or the app closed during the print.
 * - `LOAD_FAILED`: the page could not be loaded, or its web content process stopped.
 * - `HTTP_ERROR`: the page answered with an HTTP status of 400 or more.
 * - `TIMEOUT`: the content was not ready to print within `timeout`.
 * - `EMPTY_PAGE`: the page had nothing to print (see `rejectEmptyPage`).
 * - `UNSUPPORTED_CONTENT`: the URL served a file that is neither a web page nor a PDF.
 * - `PDF_FAILED`: the PDF could not be downloaded, or the download was not a PDF.
 * - `PREPARE_FAILED`: `prepareScript` threw or could not be parsed.
 * - `DIALOG_FAILED`: the system print dialog did not open.
 */
export type HtmlPrintErrorCode =
  | 'BUSY'
  | 'INVALID_ARGUMENT'
  | 'UNAVAILABLE'
  | 'LOAD_FAILED'
  | 'HTTP_ERROR'
  | 'TIMEOUT'
  | 'EMPTY_PAGE'
  | 'UNSUPPORTED_CONTENT'
  | 'PDF_FAILED'
  | 'PREPARE_FAILED'
  | 'DIALOG_FAILED';
