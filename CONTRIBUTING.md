# Contributing

This guide provides instructions for contributing to this Capacitor plugin.

## Developing

### Local Setup

1. Fork and clone the repo.
1. Install the dependencies.

   ```shell
   npm install
   ```

1. Install SwiftLint if you're on macOS.

   ```shell
   brew install swiftlint
   ```

### Scripts

#### `npm run build`

Build the plugin web assets and generate plugin API documentation using [`@capacitor/docgen`](https://github.com/ionic-team/capacitor-docgen).

It will compile the TypeScript code from `src/` into ESM JavaScript in `dist/esm/`. These files are used in apps with bundlers when your plugin is imported.

Then, Rollup will bundle the code into a single file at `dist/plugin.js`. This file is used in apps without bundlers by including it as a script in `index.html`.

It also writes the shared prepare step, `pipeline/prepare.js`, into `PreparePipeline.java` and
`PreparePipeline.swift` (`npm run embed`). Edit the prepare step only in `pipeline/prepare.js`.

#### `npm test`

Runs the prepare step in Chromium and WebKit (install them once with
`npx playwright-core install chromium webkit`), and checks that the TypeScript contract and both
native engines agree on names, error codes, option keys, messages and defaults. Run
`npm run build` first: one test checks the contents of the npm package.

#### `node scripts/check-android-device.mjs`

Runs the plugin's scenarios through the example app on a connected Android device or emulator.
See the comment at the top of the script for what it needs.

#### `npm run verify`

Build and validate the web and native projects.

This is useful to run in CI to verify that the plugin builds for all platforms.

#### `npm run lint` / `npm run fmt`

Check formatting and code quality, autoformat/autofix if possible.

This template is integrated with ESLint, Prettier, and SwiftLint. Using these tools is completely optional, but the [Capacitor Community](https://github.com/capacitor-community/) strives to have consistent code style and structure for easier cooperation.

## Publishing

There is a `prepublishOnly` hook in `package.json` which prepares the plugin before publishing, so all you need to do is run:

```shell
npm publish
```

> **Note**: The [`files`](https://docs.npmjs.com/cli/v7/configuring-npm/package-json#files) array in `package.json` specifies which files get published. If you rename files/directories or add files elsewhere, you may need to update it.
