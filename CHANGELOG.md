# Changelog

## Unreleased

First version.

- `printHtml` and `printUrl` print through the system print dialog on Android and iOS, from an
  offscreen web view. A URL that serves a PDF prints the PDF itself.
- Options: `jobName`, `paper` (`a4`, `letter`), `timeout`, `loader`, `prepareScript`,
  `upgradeInsecureImages`, `imageTimeout`, `rejectEmptyPage`; `baseUrl` for `printHtml` and
  `headers` for `printUrl`.
- Eleven error codes, the same on both platforms.
- One in-page prepare step (`pipeline/prepare.js`) shared by both engines.
- Not yet run on iOS: see the README's verification status.
