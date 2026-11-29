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
- iOS builds and passes its unit tests in CI, but the print flow has not yet run on an iOS
  simulator or device: see the README's verification status.
