# capacitor-html-print

Print HTML documents and web pages through the system print dialog, without leaving your
Capacitor app.

- `printHtml` prints an HTML string; `printUrl` prints a web page, or a PDF as it is.
- The content is laid out in an offscreen web view, so the user stays in the app.
- A prepare step runs in the page before it prints: your own script, a wait for images, and a
  check that there is something to print.
- One API, the same behavior and the same error codes on Android and iOS.

## Platforms

| Platform | Supported                                   | Engine                                                      |
| -------- | ------------------------------------------- | ----------------------------------------------------------- |
| Android  | 6.0 (API 23) and later                      | `WebView` print adapter, `PrintManager`                     |
| iOS      | 14 and later                                | `WKWebView` print formatter, `UIPrintInteractionController` |
| Web      | No: every call rejects with `UNIMPLEMENTED` |                                                             |

Built for Capacitor 7. See [Verification status](#verification-status) for what has been tested where.

## Install

The package is not published to npm yet. Install it from a local checkout:

```bash
npm install ../capacitor-html-print
npx cap sync
```

## Usage

```ts
import { HtmlPrint } from 'capacitor-html-print';

// An HTML document
const { completed } = await HtmlPrint.printHtml({
  html: '<h1>Receipt</h1><p>Total: 12.50</p>',
  jobName: 'Receipt 1001',
  paper: 'a4',
});

// A web page, with a header the server needs
await HtmlPrint.printUrl({
  url: 'https://example.com/orders/1001/print',
  headers: { Authorization: `Bearer ${token}` },
});

// Wait for content the page renders late, and handle failures by code
try {
  await HtmlPrint.printUrl({
    url: 'https://example.com/report',
    prepareScript: "await document.fonts.ready; document.querySelector('.toolbar')?.remove();",
  });
} catch (error) {
  if (error.code === 'HTTP_ERROR' || error.code === 'LOAD_FAILED') {
    // offer a retry
  }
}
```

`completed` is `true` when the user sent the job, and `false` when they closed the dialog
without printing.

## How a print works

1. The content loads into an offscreen web view at A4 width (794 CSS px). A page's own calls to
   `window.print()` are ignored.
2. A URL that serves a PDF is downloaded instead (with your `headers`) and printed as it is. Any
   other file rejects with `UNSUPPORTED_CONTENT`; an HTTP status of 400 or more rejects with
   `HTTP_ERROR`.
3. Once the page has loaded, the prepare step runs in it:
   1. your `prepareScript`, awaited;
   2. `http:` images rewritten to `https:`, if `upgradeInsecureImages` is set;
   3. a wait of up to `imageTimeout` for every image to load and decode (broken images do not
      hold it up);
   4. the empty-page check (`rejectEmptyPage`).
4. The system print dialog opens. While the content loads, an overlay covers the app and takes
   every tap.

The prepare step is one JavaScript function, [`pipeline/prepare.js`](pipeline/prepare.js),
which both native engines embed verbatim.

## Options

Both methods take these options.

| Option                  | Type                     | Default                      | Description                                                |
| ----------------------- | ------------------------ | ---------------------------- | ---------------------------------------------------------- |
| `jobName`               | `string`                 | the app's name               | Job name in the printer queue; file name of a saved PDF.   |
| `paper`                 | `'a4' \| 'letter'`       | printer or region default    | Paper the dialog starts on. The user can change it.        |
| `timeout`               | `number` (ms)            | `30000`                      | Longest wait for the content to be ready to print.         |
| `loader`                | `LoaderOptions \| false` | spinner on a dimmed backdrop | Overlay while loading; `false` shows none.                 |
| `prepareScript`         | `string`                 |                              | Body of an async function run in the page before printing. |
| `upgradeInsecureImages` | `boolean`                | `false`                      | Rewrite `http:` image URLs to `https:`.                    |
| `imageTimeout`          | `number` (ms)            | `10000`                      | Longest wait for images; `0` skips the wait.               |
| `rejectEmptyPage`       | `boolean`                | `true`                       | Reject with `EMPTY_PAGE` instead of printing a blank page. |

`LoaderOptions`:

| Option          | Type     | Default       | Description                                                                             |
| --------------- | -------- | ------------- | --------------------------------------------------------------------------------------- |
| `image`         | `string` | spinner       | Image in your web assets, relative to the web root (`assets/loader.gif`). GIFs animate. |
| `size`          | `number` | `96`          | Size of the image's longer side, in dp (Android) or points (iOS).                       |
| `backdropColor` | `string` | `'#0000004D'` | `#RRGGBB` or `#RRGGBBAA`.                                                               |

Method-specific options:

| Method      | Option            | Description                                                                                                                    |
| ----------- | ----------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| `printHtml` | `html` (required) | The HTML document.                                                                                                             |
| `printHtml` | `baseUrl`         | `http(s)` URL that relative links resolve against. Without it, use absolute URLs or data URIs.                                 |
| `printUrl`  | `url` (required)  | `http(s)` URL of the page or PDF.                                                                                              |
| `printUrl`  | `headers`         | Headers for the request for `url`, and for a PDF download from the same origin. The page's own sub-requests do not carry them. |

An invalid option rejects with `INVALID_ARGUMENT` and a message naming it, such as
`paper must be 'a4' or 'letter'`. `timeout` and `imageTimeout` above 2147483647 ms (about 24.8 days)
are capped there.

## Error codes

| Code                  | When                                                                           |
| --------------------- | ------------------------------------------------------------------------------ |
| `BUSY`                | Another print is in progress. Only one runs at a time.                         |
| `INVALID_ARGUMENT`    | An option is missing or invalid.                                               |
| `UNAVAILABLE`         | There is no app view to print from, or the app closed during the print.        |
| `LOAD_FAILED`         | The page could not be loaded, or its web content process stopped.              |
| `HTTP_ERROR`          | The page answered with an HTTP status of 400 or more.                          |
| `TIMEOUT`             | The content was not ready to print within `timeout`.                           |
| `EMPTY_PAGE`          | The page had nothing to print (no text, images, SVG, canvas, video or embeds). |
| `UNSUPPORTED_CONTENT` | The URL served a file that is neither a web page nor a PDF.                    |
| `PDF_FAILED`          | The PDF could not be downloaded, or the download was not a PDF.                |
| `PREPARE_FAILED`      | `prepareScript` threw or could not be parsed.                                  |
| `DIALOG_FAILED`       | The system print dialog did not open, or (iOS) reported a print error.         |

## Platform differences

These come from the platforms and are not hidden by the plugin:

- **Cancelling while loading.** On Android, pressing Back or leaving the app before the dialog
  opens cancels the print (`completed: false`): Android cannot show the dialog over an app in
  the background. iOS has no Back button, and leaving the app does not cancel.
- **Page layout.** Android prints through Chromium, as Chrome would; iOS through WebKit, as
  Safari would. Margins differ: Android uses the printer's margins (none for Save as PDF), iOS
  its own default margins.
- **`position: fixed`.** Chromium prints fixed elements against the page; WebKit against the web
  view, so they can land on top of other content. Adjust them for print in `prepareScript`, for
  example:

  ```js
  for (const element of document.querySelectorAll('body *')) {
    if (getComputedStyle(element).position === 'fixed') element.style.position = 'static';
  }
  ```

- **Long pages on iOS.** The web view grows to the page's height before printing, up to 30,000
  points; content below that is not printed.
- **HTTP 204.** Both platforms reject with `EMPTY_PAGE`, or print a blank page with
  `rejectEmptyPage: false`. Android gets there through the empty-page check; iOS from the status,
  loading an empty document in place of the response WebKit would stop on.
- **Animated loader.** GIFs animate on Android 9+ and on iOS. Android 8 and older show the first
  frame.
- **iPad.** The print sheet is a popover anchored at the middle of the app.

## Security notes

- `prepareScript` runs inside the page with that page's privileges. Pass only scripts you wrote.
- Only `http` and `https` URLs are accepted. The page may navigate to other web pages, but not
  open other apps or schemes.
- Page loads share your app's web view cookies. PDF downloads never carry those cookies, and
  carry your `headers` only to the origin (scheme, host and port) of `url`: when the server
  redirects to another origin, such as a signed storage link, the headers are left out. A PDF
  link that works only once fails, because the PDF is downloaded again outside the web view.
- Cleartext `http` is subject to your app's own policy (Android network security config, iOS
  App Transport Security).
- `loader.image` must be a path inside your web assets; `..` and URLs are rejected.

## Verification status

| Check                                                                                                                                                        | Where                                                                  | Status             |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------ | ---------------------------------------------------------------------- | ------------------ |
| TypeScript build (strict), ESLint, Prettier                                                                                                                  | local + CI                                                             | passing            |
| Prepare step in real engines: 12 cases in Chromium and in WebKit                                                                                             | `npm test`                                                             | passing            |
| Contract between TypeScript, Java and Swift (names, codes, options, messages, defaults, package contents)                                                    | `npm test`                                                             | passing            |
| Android build, lint and JVM unit tests (option rules, PDF signature)                                                                                         | `npm run verify:android`, local + CI                                   | passing            |
| Android scenarios on an emulator (Android 14, API 34): every error path, `BUSY`, Back/leave-app cancel, the dialog for HTML, web pages and PDFs, Save as PDF | [`scripts/check-android-device.mjs`](scripts/check-android-device.mjs) | 22/22 passing      |
| iOS build (Xcode 16.4) and XCTest unit tests of the option rules (16) on the iOS 18.5 simulator                                                              | CI on macOS                                                            | passing            |
| iOS print flow (web view, prepare step, print sheet) on a simulator or device                                                                                |                                                                        | **not yet run**    |
| Physical Android devices, physical iPhone and iPad, real printers                                                                                            |                                                                        | **not yet tested** |

On iOS only the build and the option rules are verified so far; do not rely on iOS printing until
the print flow has run on a simulator and a device.

## Development

```bash
npm install
npm run build            # embeds the prepare step, generates the API docs, builds dist/
npm test                 # prepare step in Chromium and WebKit, cross-platform contract
npm run verify:android   # Android build and unit tests
npm run verify:ios       # iOS build (macOS)
```

The tests launch Chromium and WebKit through `playwright-core`; install them once with
`npx playwright-core install chromium webkit`. Locally, an installed Chrome or Edge is used when
Playwright's Chromium is missing.

To check a connected Android device or emulator, build and install [`example-app`](example-app),
then run `node scripts/check-android-device.mjs`.

Edit the prepare step in `pipeline/prepare.js` only; `npm run build` (or `npm run embed`) writes
it into the native sources, and `npm test` fails when they are out of date.

## API reference

<docgen-index>

* [`printHtml(...)`](#printhtml)
* [`printUrl(...)`](#printurl)
* [Interfaces](#interfaces)
* [Type Aliases](#type-aliases)

</docgen-index>

<docgen-api>
<!--Update the source file JSDoc comments and rerun docgen to update the docs below-->

Prints HTML documents and web pages through the system print dialog, without leaving the app.

Each call lays the content out in an offscreen web view, runs the prepare steps described on
{@link PrintOptions}, and opens the print dialog (iOS: the print sheet) over the app. The promise
settles when the dialog closes. Only one print runs at a time.

When a print cannot be made, the promise rejects with an error whose `code` is one of
{@link HtmlPrintErrorCode}. On the web every call rejects with Capacitor's `UNIMPLEMENTED`.

### printHtml(...)

```typescript
printHtml(options: PrintHtmlOptions) => Promise<PrintResult>
```

Prints an HTML document.

| Param         | Type                                                          |
| ------------- | ------------------------------------------------------------- |
| **`options`** | <code><a href="#printhtmloptions">PrintHtmlOptions</a></code> |

**Returns:** <code>Promise&lt;<a href="#printresult">PrintResult</a>&gt;</code>

--------------------


### printUrl(...)

```typescript
printUrl(options: PrintUrlOptions) => Promise<PrintResult>
```

Prints the web page at `url`. A URL that serves a PDF prints the PDF itself.

| Param         | Type                                                        |
| ------------- | ----------------------------------------------------------- |
| **`options`** | <code><a href="#printurloptions">PrintUrlOptions</a></code> |

**Returns:** <code>Promise&lt;<a href="#printresult">PrintResult</a>&gt;</code>

--------------------


### Interfaces


#### PrintResult

| Prop            | Type                 | Description                                                                                                                                                             |
| --------------- | -------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **`completed`** | <code>boolean</code> | `true` when the user sent the print job. `false` when they closed the dialog without printing, or (Android) pressed Back or left the app while the content was loading. |


#### PrintHtmlOptions

| Prop          | Type                | Description                                                                                                                                               |
| ------------- | ------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **`html`**    | <code>string</code> | The HTML document to print.                                                                                                                               |
| **`baseUrl`** | <code>string</code> | An `http` or `https` URL that the document's relative links resolve against. Without it the document must be self-contained (absolute URLs or data URIs). |


#### PrintUrlOptions

| Prop          | Type                                                            | Description                                                                                                                                                                                                                                                                            |
| ------------- | --------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **`url`**     | <code>string</code>                                             | `http` or `https` URL of the page or PDF to print.                                                                                                                                                                                                                                     |
| **`headers`** | <code><a href="#record">Record</a>&lt;string, string&gt;</code> | HTTP headers sent with the request for `url`, and with the download of a PDF it serves when that download has the same origin (scheme, host and port) as `url`: after a redirect to another origin they are left out. The page's own sub-requests (images, scripts) do not carry them. |


### Type Aliases


#### Record

Construct a type with a set of properties K of type T

<code>{ [P in K]: T; }</code>

</docgen-api>

## License

No license has been chosen yet. Until one is added, all rights are reserved.
