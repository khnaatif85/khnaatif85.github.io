# INOWER LFP website

This folder is the app. The Android app on customers' phones opens this website, so replacing these files updates the app.

- `index.html` is the whole app. Near the top, `window.APP={testing:true,look:'1'}` controls the testing phase. Set `testing` to `false` and `look` to `'1'` (Sport) or `'3'` (Vintage) when one look is chosen.
- `sw.js` keeps a copy on the phone for use without internet. Raise the version number in it with every upload.
- `manifest.webmanifest` and `icons` hold the app name and icon.
- `fonts` holds Exo 2 and Saira Semi Condensed, both under the SIL Open Font License 1.1 (https://openfontlicense.org).

Do not delete `.well-known/assetlinks.json` or `.nojekyll` from the repository. Without them the Android app shows a browser address bar.
