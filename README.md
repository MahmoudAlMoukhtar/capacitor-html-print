# capacitor-html-print

Print HTML documents and web pages through the system print dialog, inside a Capacitor app

## Install

```bash
npm install capacitor-html-print
npx cap sync
```

## API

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

| Prop          | Type                                                            | Description                                                                                                                                             |
| ------------- | --------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **`url`**     | <code>string</code>                                             | `http` or `https` URL of the page or PDF to print.                                                                                                      |
| **`headers`** | <code><a href="#record">Record</a>&lt;string, string&gt;</code> | HTTP headers sent with the request for `url` and with the download of a PDF it serves. The page's own sub-requests (images, scripts) do not carry them. |


### Type Aliases


#### Record

Construct a type with a set of properties K of type T

<code>{ [P in K]: T; }</code>

</docgen-api>
