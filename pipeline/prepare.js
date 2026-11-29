// The in-page step between loading a page and printing it. The Android and iOS engines both
// embed this function verbatim (scripts/embed-pipeline.mjs writes it into PreparePipeline.java
// and PreparePipeline.swift), so the page is prepared the same way on both platforms. It must
// stay a single self-contained function: no imports, no globals besides the DOM.
//
// options:   { upgradeInsecureImages: boolean, imageTimeout: number, rejectEmptyPage: boolean }
// script:    the app's prepareScript as an async function, or undefined
// hasScript: whether the app passed a prepareScript (a script that failed to parse leaves
//            `script` undefined, which must not pass silently)
//
// Resolves to { height } on success, or { error, message } with an HtmlPrintErrorCode.
async function prepareForPrint(options, script, hasScript) {
  if (hasScript) {
    if (typeof script !== 'function') {
      return { error: 'PREPARE_FAILED', message: 'prepareScript could not be parsed' };
    }
    try {
      await script();
    } catch (error) {
      const message = error && error.message ? error.message : String(error);
      return { error: 'PREPARE_FAILED', message: 'prepareScript failed: ' + message };
    }
  }

  const images = Array.from(document.images);
  if (options.upgradeInsecureImages) {
    for (const image of images) {
      if (image.src.indexOf('http:') === 0) {
        image.src = 'https:' + image.src.slice(5);
      }
    }
  }

  if (options.imageTimeout > 0 && images.length > 0) {
    const deadline = new Promise((done) => setTimeout(done, options.imageTimeout));
    const loaded = Promise.all(
      images.map((image) =>
        image.complete
          ? null
          : new Promise((done) => {
              image.addEventListener('load', done, { once: true });
              image.addEventListener('error', done, { once: true });
            }),
      ),
    );
    await Promise.race([loaded, deadline]);
    const decoded = Promise.all(
      images.map((image) => (typeof image.decode === 'function' ? image.decode().catch(() => null) : null)),
    );
    await Promise.race([decoded, deadline]);
  }

  const body = document.body;
  const empty =
    !body ||
    (body.innerText.trim() === '' &&
      images.length === 0 &&
      body.querySelector('svg, canvas, video, iframe, object, embed') === null);
  if (options.rejectEmptyPage && empty) {
    return { error: 'EMPTY_PAGE', message: 'The page has nothing to print' };
  }

  // Only iOS uses the height: it makes its web view as tall as the page before printing.
  const scale = window.visualViewport ? window.visualViewport.scale : 1;
  return { height: Math.ceil(document.documentElement.scrollHeight * scale) };
}
