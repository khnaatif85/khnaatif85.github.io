# Inower website

This folder is the app for the browser. The Android app has the same screens inside. It looks here for newer ones by itself and uses them from its next start.

- `index.html` is the whole app.
- `privacy.html` is the privacy policy. Google Play and the app link to it, so its address must not change.
- `app.json` lists the files with a version number and their fingerprints. After any change to a file it must be made new, with a higher number. Without that, the Android app ignores the change.
- `sw.js` keeps a copy on the phone for use without internet. Raise the version number in it with every upload.
- `manifest.webmanifest` and `icons` hold the app name and icon.
- `fonts` holds Saira Semi Condensed, under the SIL Open Font License 1.1 (https://openfontlicense.org).

Do not delete `.well-known/assetlinks.json` or `.nojekyll` from the repository. The first Android app, the one with the green logo, needs them.
