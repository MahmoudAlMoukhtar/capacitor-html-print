// Runs the plugin on a connected Android device or emulator through the example app, and checks
// each scenario's outcome. It calls Capacitor.Plugins.HtmlPrint over the app WebView's DevTools
// socket and reads the screen with uiautomator to see whether the system print dialog opened.
//
// Needs: a debug build of example-app installed or given as the argument (debug builds allow
// WebView debugging), adb (ANDROID_HOME, ANDROID_SDK_ROOT or PATH), one device (or ANDROID_SERIAL),
// network access for the public test URLs (example.com, httpbin.org, w3.org), and "Save as PDF"
// as the default print destination for the last scenario. The print dialog's controls are matched
// by AOSP resource ids, so a manufacturer's own print UI may need adjusting.
//
// Usage: node scripts/check-android-device.mjs [path/to/app-debug.apk]
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT;
const ADB =
  sdk && existsSync(join(sdk, 'platform-tools', 'adb.exe'))
    ? join(sdk, 'platform-tools', 'adb.exe')
    : sdk && existsSync(join(sdk, 'platform-tools', 'adb'))
      ? join(sdk, 'platform-tools', 'adb')
      : 'adb';
const APP = JSON.parse(readFileSync(new URL('../example-app/capacitor.config.json', import.meta.url), 'utf8')).appId;
const APK =
  process.argv[2] ||
  fileURLToPath(new URL('../example-app/android/app/build/outputs/apk/debug/app-debug.apk', import.meta.url));
process.argv[2] ||
  new URL('../example-app/android/app/build/outputs/apk/debug/app-debug.apk', import.meta.url).pathname.replace(
    /^\/([A-Za-z]:)/,
    '$1',
  );
const adb = (...args) => execFileSync(ADB, args, { encoding: 'utf8', maxBuffer: 1 << 26 });
const sleep = (ms) => new Promise((done) => setTimeout(done, ms));

async function waitForBoot() {
  adb('wait-for-device');
  for (let i = 0; i < 120; i++) {
    if (adb('shell', 'getprop', 'sys.boot_completed').trim() === '1') return;
    await sleep(2000);
  }
  throw new Error('emulator did not boot');
}

/** The current UI tree, or '' when uiautomator could not dump it (never a stale earlier dump). */
function screen() {
  try {
    adb('shell', 'rm', '-f', '/sdcard/ui.xml');
    adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml');
    return adb('shell', 'cat', '/sdcard/ui.xml');
  } catch {
    return '';
  }
}

async function waitForScreen(predicate, ms = 20000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const xml = screen();
    if (predicate(xml)) return xml;
    await sleep(700);
  }
  return null;
}

const dialogOpen = (xml) => xml.includes('package="com.android.printspooler"');

function tap(xml, attr, value) {
  const node = xml.split('<node').find((n) => n.includes(`${attr}="${value}"`));
  if (!node) return false;
  const [, x1, y1, x2, y2] = node.match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/).map(Number);
  adb('shell', 'input', 'tap', String((x1 + x2) >> 1), String((y1 + y2) >> 1));
  return true;
}

/** The DevTools socket of the app's current process only, so a socket left by an earlier process is never used. */
async function connect() {
  for (let i = 0; i < 60; i++) {
    let pid = '';
    try {
      pid = adb('shell', 'pidof', APP).trim().split(/\s+/)[0];
    } catch {
      // pidof exits with 1 while the process does not exist yet
    }
    if (pid) {
      try {
        adb('forward', 'tcp:9333', 'localabstract:webview_devtools_remote_' + pid);
        const targets = await (await fetch('http://127.0.0.1:9333/json')).json();
        const page = targets.find((t) => t.type === 'page' && /^https?:\/\/localhost/.test(t.url));
        if (page) return page.webSocketDebuggerUrl;
      } catch {
        // the process or its WebView is not ready yet
      }
    }
    await sleep(1000);
  }
  throw new Error('no DevTools socket for the app WebView');
}

let ws;
let nextId = 1;
const pending = new Map();
function evaluate(expression) {
  const id = nextId++;
  ws.send(
    JSON.stringify({ id, method: 'Runtime.evaluate', params: { expression, awaitPromise: true, returnByValue: true } }),
  );
  return new Promise((done) => pending.set(id, done)).then((m) => m.result?.result?.value ?? m);
}

// Starts a call without waiting; its outcome lands in window.__r[name].
const start = (name, call) =>
  evaluate(`(window.__r = window.__r || {}, window.__r[${JSON.stringify(name)}] = 'pending',
    Capacitor.Plugins.HtmlPrint.${call}.then((r) => window.__r[${JSON.stringify(name)}] = JSON.stringify(r),
      (e) => window.__r[${JSON.stringify(name)}] = e.code + ': ' + e.message), 'started')`);
async function outcome(name, ms = 40000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const value = await evaluate(`window.__r[${JSON.stringify(name)}]`);
    if (value !== 'pending') return value;
    await sleep(300);
  }
  return 'STILL PENDING';
}
const results = [];
const record = (scenario, expected, actual, note = '') => {
  const pass = typeof expected === 'function' ? expected(actual) : actual === expected;
  results.push({ scenario, pass, actual, note });
  console.log(`${pass ? 'PASS' : 'FAIL'}  ${scenario}\n      -> ${actual}${note ? '  (' + note + ')' : ''}`);
};

async function run(name, call, expected) {
  await start(name, call);
  record(name, expected, await outcome(name));
}

/** A call that should open the print dialog: check it opened, cancel it with Back, expect completed:false. */
async function dialogThenCancel(name, call) {
  await start(name, call);
  const xml = await waitForScreen(dialogOpen, 45000);
  if (!xml) {
    record(name + ' opens the print dialog', true, false, 'outcome: ' + (await outcome(name, 1000)));
    return;
  }
  record(name + ' opens the print dialog', true, true);
  adb('shell', 'input', 'keyevent', 'KEYCODE_BACK');
  record(name + ' resolves after Back closes it', '{"completed":false}', await outcome(name));
}

/** A fresh app process, so one scenario's leftovers never reach the next. */
async function restart() {
  if (ws) ws.close();
  adb('shell', 'am', 'force-stop', APP);
  adb('shell', 'am', 'start', '-n', `${APP}/.MainActivity`);
  ws = new WebSocket(await connect());
  await new Promise((done) => (ws.onopen = done));
  ws.onmessage = (event) => {
    const message = JSON.parse(event.data);
    if (pending.has(message.id)) {
      pending.get(message.id)(message);
      pending.delete(message.id);
    }
  };
  // Wait for the app's JavaScript, not a fixed time: a cold start can take several seconds.
  for (let i = 0; i < 40; i++) {
    if ((await evaluate("typeof Capacitor !== 'undefined' && Capacitor.isPluginAvailable('HtmlPrint')")) === true)
      return;
    await sleep(500);
  }
  throw new Error('the app did not load Capacitor and the HtmlPrint plugin');
}

await waitForBoot();
console.log(
  'booted:',
  adb('shell', 'getprop', 'ro.build.version.release').trim(),
  'API',
  adb('shell', 'getprop', 'ro.build.version.sdk').trim(),
);
if (existsSync(APK)) adb('install', '-r', '-t', APK);
await restart();

record(
  'plugin is registered',
  true,
  await evaluate("Capacitor.isPluginAvailable('HtmlPrint') && Capacitor.getPlatform() === 'android'"),
);
await run(
  'INVALID_ARGUMENT',
  "printHtml({ html: '<p>x</p>', paper: 'legal' })",
  "INVALID_ARGUMENT: paper must be 'a4' or 'letter'",
);
await run(
  'INVALID_ARGUMENT url',
  "printUrl({ url: 'file:///sdcard/a.html' })",
  'INVALID_ARGUMENT: url must be an http or https URL',
);
await run(
  'EMPTY_PAGE',
  "printHtml({ html: '<body>  </body>', loader: false })",
  'EMPTY_PAGE: The page has nothing to print',
);
await run(
  'PREPARE_FAILED (throws)',
  `printHtml({ html: '<p>x</p>', prepareScript: "throw new Error('demo')" })`,
  'PREPARE_FAILED: prepareScript failed: demo',
);
await run(
  'PREPARE_FAILED (does not parse)',
  "printHtml({ html: '<p>x</p>', prepareScript: 'this is not ( js' })",
  'PREPARE_FAILED: prepareScript could not be parsed',
);
await run(
  'TIMEOUT',
  "printHtml({ html: '<p>x</p>', timeout: 1000, prepareScript: 'await new Promise((r) => setTimeout(r, 4000));' })",
  'TIMEOUT: The content was not ready to print within 1000 ms',
);

// BUSY: a first print still loading, then a second call.
await restart();
await start(
  'first',
  "printHtml({ html: '<p>first</p>', prepareScript: 'await new Promise((r) => setTimeout(r, 6000));' })",
);
await run('BUSY', "printHtml({ html: '<p>second</p>' })", 'BUSY: Another print is in progress');
await sleep(1000);
// Back while the first is still loading cancels it.
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK');
record('Back during loading cancels the print', '{"completed":false}', await outcome('first', 10000));

// Leaving the app while loading cancels too.
await restart();
await start(
  'pause',
  "printHtml({ html: '<p>x</p>', prepareScript: 'await new Promise((r) => setTimeout(r, 6000));' })",
);
await sleep(1000);
adb('shell', 'input', 'keyevent', 'KEYCODE_HOME');
await sleep(1500);
adb('shell', 'am', 'start', '-n', `${APP}/.MainActivity`);
await sleep(1000);
record('Leaving the app during loading cancels the print', '{"completed":false}', await outcome('pause', 10000));

await restart();
await dialogThenCancel(
  'printHtml',
  "printHtml({ html: '<h1>Invoice</h1><p dir=\"rtl\">مرحبا</p>', jobName: 'Emulator check', paper: 'a4' })",
);
await dialogThenCancel(
  'printHtml with prepareScript',
  "printHtml({ html: '<body></body>', prepareScript: \"document.body.innerHTML = '<h1>late</h1>';\" })",
);
await dialogThenCancel('printUrl (web page)', "printUrl({ url: 'https://example.com/' })");
await dialogThenCancel(
  'printUrl (PDF)',
  "printUrl({ url: 'https://www.w3.org/WAI/ER/tests/xhtml/testfiles/resources/pdf/dummy.pdf' })",
);
await run(
  'HTTP_ERROR',
  "printUrl({ url: 'https://httpbin.org/status/404' })",
  'HTTP_ERROR: The page answered HTTP 404',
);
await run(
  'HTTP 204 -> EMPTY_PAGE',
  "printUrl({ url: 'https://httpbin.org/status/204' })",
  'EMPTY_PAGE: The page has nothing to print',
);
await run(
  'UNSUPPORTED_CONTENT',
  "printUrl({ url: 'https://httpbin.org/bytes/64' })",
  'UNSUPPORTED_CONTENT: The URL served a file that is neither a web page nor a PDF',
);

// completed:true through Save as PDF.
await restart();
await start('save', "printHtml({ html: '<h1>Saved by the emulator check</h1>', jobName: 'html-print-check' })");
let xml = await waitForScreen(dialogOpen, 45000);
let saved = false;
xml = xml && (await waitForScreen((x) => x.includes('com.android.printspooler:id/print_button'), 15000));
if (xml && tap(xml, 'resource-id', 'com.android.printspooler:id/print_button')) {
  xml = await waitForScreen((x) => x.includes('text="SAVE"'), 20000);
  if (xml) saved = tap(xml, 'text', 'SAVE');
}
record(
  'Save as PDF resolves completed:true',
  '{"completed":true}',
  saved ? await outcome('save') : 'could not drive the Save as PDF UI: ' + (await outcome('save', 1000)),
);
if (!saved) adb('shell', 'input', 'keyevent', 'KEYCODE_BACK');

ws.close();
const failed = results.filter((r) => !r.pass);
console.log(`\n${results.length - failed.length}/${results.length} passed`);
process.exit(failed.length ? 1 : 0);
