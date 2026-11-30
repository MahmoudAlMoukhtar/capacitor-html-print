// Checks that the TypeScript contract and both native engines agree: names, error codes,
// option keys, messages and defaults, plus the embedded prepare step and the npm package.
// The engines cannot be built side by side here, so drift between them is caught at the source.
import assert from 'node:assert/strict';
import { execSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

import { pipelineSource, renderJava, renderSwift, targets } from '../scripts/embed-pipeline.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const read = (path) => readFileSync(join(root, path), 'utf8').replace(/\r\n/g, '\n');
const javaDir = 'android/src/main/java/io/github/mahmoudalmoukhtar/htmlprint/';
const swiftDir = 'ios/Sources/HtmlPrintPlugin/';

const ts = read('src/definitions.ts');
const index = read('src/index.ts');
const java = {
  plugin: read(javaDir + 'HtmlPrintPlugin.java'),
  settings: read(javaDir + 'PrintSettings.java'),
  errors: read(javaDir + 'ErrorCode.java'),
  pdf: read(javaDir + 'PdfPrinting.java'),
};
const swift = {
  plugin: read(swiftDir + 'HtmlPrintPlugin.swift'),
  settings: read(swiftDir + 'PrintSettings.swift'),
  errors: read(swiftDir + 'ErrorCode.swift'),
};

const sorted = (values) => [...new Set(values)].sort();
const all = (text, pattern) => [...text.matchAll(pattern)].map((match) => match[1]);

function tsInterface(name) {
  const start = ts.indexOf(`export interface ${name} `);
  assert.ok(start >= 0, `interface ${name} exists`);
  return ts.slice(ts.indexOf('{', start), ts.indexOf('\n}', start));
}

test('the plugin registers under the same name everywhere', () => {
  assert.match(index, /registerPlugin<HtmlPrintPlugin>\('HtmlPrint'/);
  assert.match(java.plugin, /@CapacitorPlugin\(name = "HtmlPrint"\)/);
  assert.match(swift.plugin, /jsName = "HtmlPrint"/);
});

test('both engines expose exactly the methods of HtmlPrintPlugin', () => {
  const declared = sorted(all(tsInterface('HtmlPrintPlugin'), /^\s+(\w+)\(options/gm));
  assert.deepEqual(declared, ['printHtml', 'printUrl']);
  assert.deepEqual(sorted(all(java.plugin, /@PluginMethod\s+public void (\w+)\(PluginCall/g)), declared);
  assert.deepEqual(sorted(all(swift.plugin, /CAPPluginMethod\(name: "(\w+)"/g)), declared);
  assert.deepEqual(sorted(all(swift.plugin, /@objc func (\w+)\(_ call: CAPPluginCall\)/g)), declared);
});

test('the error codes are the same in TypeScript, Java and Swift', () => {
  const declared = sorted(all(ts.slice(ts.indexOf('export type HtmlPrintErrorCode')), /'([A-Z_]+)'/g));
  assert.equal(declared.length, 11);
  const javaEnum = java.errors.slice(java.errors.indexOf('{'), java.errors.lastIndexOf('}'));
  assert.deepEqual(sorted(all(javaEnum, /^\s+([A-Z_]+),?$/gm)), declared);
  assert.deepEqual(sorted(all(swift.errors, /case \w+ = "([A-Z_]+)"/g)), declared);
  // Every documented code is described in the type's comment.
  for (const code of declared) {
    assert.match(ts, new RegExp(`- \`${code}\`:`), `${code} is documented`);
  }
});

test('both engines read every option the contract declares', () => {
  const keys = sorted(
    ['PrintOptions', 'LoaderOptions', 'PrintHtmlOptions', 'PrintUrlOptions'].flatMap((name) =>
      all(tsInterface(name), /^ {2}(\w+)\??:/gm),
    ),
  );
  assert.ok(keys.length >= 15, `found ${keys.length} option keys`);
  for (const key of keys) {
    assert.ok(java.settings.includes(`"${key}"`), `PrintSettings.java reads "${key}"`);
    assert.ok(swift.settings.includes(`"${key}"`), `PrintSettings.swift reads "${key}"`);
  }
});

test('the README documents every option and error code', () => {
  // docgen does not follow `extends`, so the shared options and the codes are documented by hand.
  const readme = read('README.md');
  const keys = ['PrintOptions', 'LoaderOptions', 'PrintHtmlOptions', 'PrintUrlOptions'].flatMap((name) =>
    all(tsInterface(name), /^ {2}(\w+)\??:/gm),
  );
  for (const key of keys) {
    // A table row naming the option, first or after the method name: | `key` | or | `printUrl` | `key` ...
    assert.match(readme, new RegExp(`^\\|\\s*(\`\\w+\`\\s*\\|\\s*)?\`${key}\``, 'm'), `README documents option ${key}`);
  }
  for (const code of all(ts.slice(ts.indexOf('export type HtmlPrintErrorCode')), /'([A-Z_]+)'/g)) {
    assert.match(readme, new RegExp(`^\\|\\s*\`${code}\`\\s*\\|`, 'm'), `README documents error ${code}`);
  }
});

test('invalid options are reported with the same messages on both platforms', () => {
  const javaMessages = all(java.settings, /"([^"\\]*must be[^"\\]*)"/g).map((message) =>
    message.startsWith(' must be') ? '<label>' + message : message,
  );
  const swiftMessages = all(swift.settings, /"((?:\\\([^)]*\)|[^"\\])*must be(?:\\\([^)]*\)|[^"\\])*)"/g).map(
    (message) => message.replace(/\\\([^)]*\)/g, '<label>'),
  );
  assert.ok(javaMessages.length >= 12, `found ${javaMessages.length} Java messages`);
  assert.deepEqual(sorted(swiftMessages), sorted(javaMessages));
});

test('runtime failures are reported with the same messages on both platforms', () => {
  const messages = [
    'Another print is in progress',
    'There is no app view to print from',
    'The content was not ready to print within ',
    'The page could not be loaded: ',
    'The page answered HTTP ',
    "The page's web content process stopped",
    'The URL served a file that is neither a web page nor a PDF',
    'The PDF could not be downloaded',
    'The PDF could not be downloaded: HTTP ',
    'The download is not a PDF',
    'The page could not be prepared for print',
    'The print dialog did not open',
  ];
  const javaText = java.plugin + java.pdf;
  for (const message of messages) {
    assert.ok(javaText.includes(message), `Java: "${message}"`);
    assert.ok(swift.plugin.includes(message), `Swift: "${message}"`);
  }
  // The empty-page message comes from the shared step on Android and from the HTTP 204 check on iOS.
  assert.ok(pipelineSource().includes("'The page has nothing to print'"));
  assert.ok(swift.plugin.includes('"The page has nothing to print"'));
});

test('documented defaults match both engines', () => {
  const documented = (option) => {
    const block = ts.slice(0, ts.indexOf(`  ${option}?:`));
    return block.slice(block.lastIndexOf('@default') + 9, block.lastIndexOf('*/')).trim();
  };
  assert.equal(documented('timeout'), '30000');
  assert.match(java.settings, /DEFAULT_TIMEOUT_MS = 30_000;/);
  assert.match(swift.settings, /defaultTimeoutMs = 30_000/);

  assert.equal(documented('imageTimeout'), '10000');
  assert.match(java.settings, /DEFAULT_IMAGE_TIMEOUT_MS = 10_000;/);
  assert.match(swift.settings, /defaultImageTimeoutMs = 10_000/);

  assert.equal(documented('size'), '96');
  assert.match(java.settings, /DEFAULT_LOADER_SIZE = 96;/);
  assert.match(swift.settings, /defaultLoaderSize = 96\.0/);

  assert.equal(documented('backdropColor'), "'#0000004D'");
  assert.match(java.settings, /DEFAULT_BACKDROP_COLOR = 0x4D000000;/);
  assert.match(swift.settings, /defaultBackdropColor = Color\(red: 0, green: 0, blue: 0, alpha: 0x4D \/ 255\.0\)/);

  assert.equal(documented('upgradeInsecureImages'), 'false');
  assert.match(java.settings, /bool\(options, "upgradeInsecureImages", false\)/);
  assert.match(swift.settings, /bool\(options, "upgradeInsecureImages", fallback: false\)/);

  assert.equal(documented('rejectEmptyPage'), 'true');
  assert.match(java.settings, /bool\(options, "rejectEmptyPage", true\)/);
  assert.match(swift.settings, /bool\(options, "rejectEmptyPage", fallback: true\)/);
});

test('the native copies of the prepare step are up to date', () => {
  const source = pipelineSource();
  assert.equal(readFileSync(targets.java, 'utf8').replace(/\r\n/g, '\n'), renderJava(source), 'run npm run embed');
  assert.equal(readFileSync(targets.swift, 'utf8').replace(/\r\n/g, '\n'), renderSwift(source), 'run npm run embed');
});

test(
  'the npm package ships the plugin and nothing from development',
  { skip: !existsSync(join(root, 'dist/esm/index.js')) && 'run npm run build first' },
  () => {
    const [pack] = JSON.parse(execSync('npm pack --dry-run --json --ignore-scripts', { cwd: root, encoding: 'utf8' }));
    const files = pack.files.map((file) => file.path.replace(/\\/g, '/'));
    for (const required of [
      'package.json',
      'README.md',
      'LICENSE',
      'CapacitorHtmlPrint.podspec',
      'Package.swift',
      'android/build.gradle',
      'android/src/main/AndroidManifest.xml',
      javaDir + 'HtmlPrintPlugin.java',
      javaDir + 'PreparePipeline.java',
      swiftDir + 'HtmlPrintPlugin.swift',
      swiftDir + 'PreparePipeline.swift',
      'ios/Tests/HtmlPrintPluginTests/PrintSettingsTests.swift',
      'dist/esm/index.js',
      'dist/esm/index.d.ts',
      'dist/esm/definitions.d.ts',
      'dist/plugin.js',
      'dist/plugin.cjs.js',
    ]) {
      assert.ok(files.includes(required), `ships ${required}`);
    }
    for (const file of files) {
      assert.doesNotMatch(
        file,
        /^(pipeline|scripts|test|example-app|node_modules)\/|^android\/src\/test\//,
        `does not ship ${file}`,
      );
    }
  },
);
