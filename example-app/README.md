# capacitor-html-print example

A minimal Capacitor 7 app (plain JS + Vite) with one button per main option and error path of the
plugin. Each button shows the call's result, or the error's `code` and message.

1. Build the plugin at the repo root: `npm install && npm run build`
2. In this folder:
   ```
   npm install
   npm run build
   npx cap add android      # or: npx cap add ios (on a Mac)
   npx cap sync
   npx cap run android      # or: npx cap open ios, then run from Xcode
   ```

The `android/` and `ios/` folders are generated locally and are not committed.
