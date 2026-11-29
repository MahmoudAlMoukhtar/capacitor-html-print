// Runs the shared in-page prepare step (pipeline/prepare.js) in real browser engines:
// Chromium, the engine of Android's WebView, and WebKit, the engine of iOS's WKWebView.
// It is injected the way both native engines inject it: a state object under a random key,
// the app's prepareScript defined in its own evaluation, then the step itself.
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { after, before, describe, test } from 'node:test';

import { chromium, webkit } from 'playwright-core';

import { pipelineSource } from '../scripts/embed-pipeline.mjs';

const SOURCE = pipelineSource();
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
  'base64',
);
const PNG_DATA_URI = 'data:image/png;base64,' + PNG.toString('base64');
const DEFAULTS = { upgradeInsecureImages: false, imageTimeout: 10_000, rejectEmptyPage: true };

let server;
let base;

before(async () => {
  server = createServer((request, response) => {
    const url = new URL(request.url, 'http://localhost');
    if (url.pathname === '/image.png') {
      setTimeout(
        () => {
          response.writeHead(200, { 'content-type': 'image/png', 'cache-control': 'no-store' });
          response.end(PNG);
        },
        Number(url.searchParams.get('delay') ?? 0),
      );
    } else if (url.pathname === '/page') {
      response.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
      response.end(url.searchParams.get('html') ?? '');
    } else {
      response.writeHead(404);
      response.end();
    }
  });
  await new Promise((done) => server.listen(0, '127.0.0.1', done));
  base = `http://127.0.0.1:${server.address().port}`;
});

after(() => new Promise((done) => server.close(done)));

/** Chromium from Playwright's cache, or else an installed Chrome or Edge (the same engine). */
async function launchChromium() {
  try {
    return await chromium.launch();
  } catch (error) {
    if (!/Executable doesn't exist/.test(error.message)) {
      throw error;
    }
    for (const channel of ['chrome', 'msedge']) {
      try {
        return await chromium.launch({ channel });
      } catch {
        // try the next one
      }
    }
    throw error;
  }
}

const engines = [
  { name: 'Chromium (Android WebView engine)', launch: launchChromium },
  { name: 'WebKit (iOS WKWebView engine)', launch: () => webkit.launch() },
];

/** Opens `html` as a served page without waiting for its images, as a page can be when it finishes loading. */
async function open(browser, html) {
  const page = await browser.newPage();
  await page.goto(`${base}/page?html=${encodeURIComponent(html)}`, { waitUntil: 'domcontentloaded' });
  return page;
}

/** Injects and runs the prepare step as HtmlPrintPlugin.java and HtmlPrintPlugin.swift do. */
async function prepare(page, options = {}, script = undefined) {
  const state = `window[${JSON.stringify('__htmlPrint' + Math.random().toString(16).slice(2))}]`;
  await page.evaluate(`${state} = { done: false };`);
  const hasScript = script !== undefined;
  if (hasScript) {
    try {
      await page.evaluate(`${state}.script = async function () {\n${script}\n};`);
    } catch {
      // A script that does not parse leaves `script` undefined, exactly as on a device.
    }
  }
  const run = `(${SOURCE})(${JSON.stringify({ ...DEFAULTS, ...options })}, ${state}.script, ${hasScript})`;
  const started = Date.now();
  const result = await page.evaluate(run);
  return { result, elapsed: Date.now() - started };
}

const imageState = (page, id) =>
  page.evaluate((id) => {
    const image = document.getElementById(id);
    return { complete: image.complete, loaded: image.complete && image.naturalWidth > 0, src: image.src };
  }, id);

for (const engine of engines) {
  describe(engine.name, () => {
    let browser;
    before(async () => {
      browser = await engine.launch();
    });
    after(() => browser.close());

    test('waits for an image that is still loading', async () => {
      const page = await open(browser, `<p>Total</p><img id="slow" src="${base}/image.png?delay=700">`);
      const { result, elapsed } = await prepare(page, { imageTimeout: 5000 });
      assert.equal(result.error, undefined);
      assert.ok((await imageState(page, 'slow')).loaded, 'the image loaded before printing');
      assert.ok(elapsed >= 500, `waited for the image (${elapsed} ms)`);
    });

    test('stops waiting at imageTimeout and prints what is there', async () => {
      const page = await open(browser, `<p>Total</p><img id="slow" src="${base}/image.png?delay=5000">`);
      const { result, elapsed } = await prepare(page, { imageTimeout: 300 });
      assert.equal(result.error, undefined);
      assert.equal((await imageState(page, 'slow')).complete, false);
      assert.ok(elapsed < 3000, `gave up near the timeout (${elapsed} ms)`);
    });

    test('does not wait at all when imageTimeout is 0', async () => {
      const page = await open(browser, `<p>Total</p><img id="slow" src="${base}/image.png?delay=2000">`);
      const { result, elapsed } = await prepare(page, { imageTimeout: 0 });
      assert.equal(result.error, undefined);
      assert.equal((await imageState(page, 'slow')).complete, false);
      assert.ok(elapsed < 1500, `did not wait (${elapsed} ms)`);
    });

    test('a broken image does not hold the print back', async () => {
      const page = await open(browser, `<p>Total</p><img id="broken" src="${base}/missing.png">`);
      const { result, elapsed } = await prepare(page, { imageTimeout: 8000 });
      assert.equal(result.error, undefined);
      assert.ok(elapsed < 4000, `settled on the error (${elapsed} ms)`);
    });

    test('upgrades http images to https only when asked', async () => {
      const html =
        `<p>x</p><img id="plain" src="${base}/image.png">` +
        `<img id="inline" src="${PNG_DATA_URI}"><img id="secure" src="https://example.invalid/a.png">`;
      const upgraded = await open(browser, html);
      await prepare(upgraded, { upgradeInsecureImages: true, imageTimeout: 0 });
      assert.ok((await imageState(upgraded, 'plain')).src.startsWith('https://127.0.0.1:'));
      assert.equal((await imageState(upgraded, 'inline')).src, PNG_DATA_URI);
      assert.equal((await imageState(upgraded, 'secure')).src, 'https://example.invalid/a.png');

      const untouched = await open(browser, html);
      await prepare(untouched, { upgradeInsecureImages: false, imageTimeout: 0 });
      assert.ok((await imageState(untouched, 'plain')).src.startsWith('http://127.0.0.1:'));
    });

    test('rejects a page with nothing to print, unless told not to', async () => {
      const page = await open(browser, '<body>   \n </body>');
      assert.deepEqual((await prepare(page)).result, { error: 'EMPTY_PAGE', message: 'The page has nothing to print' });
      const allowed = await prepare(page, { rejectEmptyPage: false });
      assert.equal(allowed.result.error, undefined);
      assert.equal(typeof allowed.result.height, 'number');
    });

    test('counts SVG, canvas and images as something to print', async () => {
      for (const html of [
        '<svg width="20" height="20"></svg>',
        '<canvas width="5" height="5"></canvas>',
        `<img src="${PNG_DATA_URI}">`,
      ]) {
        const page = await open(browser, html);
        assert.equal((await prepare(page)).result.error, undefined, html);
      }
    });

    test('runs prepareScript first, and it may await', async () => {
      const page = await open(browser, '<body></body>');
      const script = "await new Promise((done) => setTimeout(done, 200)); document.body.innerHTML = '<h1>Late</h1>';";
      const { result, elapsed } = await prepare(page, {}, script);
      assert.equal(result.error, undefined, 'the script added content before the empty-page check');
      assert.equal(await page.evaluate(() => document.body.innerText.trim()), 'Late');
      assert.ok(elapsed >= 150, `awaited the script (${elapsed} ms)`);
    });

    test('waits for images that prepareScript adds', async () => {
      const page = await open(browser, '<p>Receipt</p>');
      const script = `const image = document.createElement('img'); image.id = 'added'; image.src = '${base}/image.png?delay=600'; document.body.appendChild(image);`;
      const { result } = await prepare(page, { imageTimeout: 5000 }, script);
      assert.equal(result.error, undefined);
      assert.ok((await imageState(page, 'added')).loaded);
    });

    test('a prepareScript that throws rejects with PREPARE_FAILED', async () => {
      const page = await open(browser, '<p>x</p>');
      const { result } = await prepare(page, {}, "throw new Error('no data');");
      assert.equal(result.error, 'PREPARE_FAILED');
      assert.equal(result.message, 'prepareScript failed: no data');
    });

    test('a prepareScript that does not parse rejects with PREPARE_FAILED', async () => {
      const page = await open(browser, '<p>x</p>');
      const { result } = await prepare(page, {}, 'this is not ( javascript');
      assert.deepEqual(result, { error: 'PREPARE_FAILED', message: 'prepareScript could not be parsed' });
    });

    test('reports the height of the whole page', async () => {
      const page = await open(browser, '<div style="height: 3000px">Tall</div><p>End</p>');
      const { result } = await prepare(page);
      assert.ok(result.height >= 3000, `height ${result.height}`);
    });
  });
}
