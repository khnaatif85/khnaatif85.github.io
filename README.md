# INOWER LFP - installable app package

Files: index.html (the app), manifest.webmanifest, sw.js (offline cache), icons/.

1. Host this folder over HTTPS (e.g. GitHub Pages).
2. Open the hosted address at pwabuilder.com, choose Android, and generate the package (.aab).
   Choose a package ID such as com.inower.lfp and let PWABuilder create the signing key. Keep the key file and its password safe.
3. Upload the .aab in Play Console: Test and release > Testing > Internal testing.
4. Add the Digital Asset Links file (.well-known/assetlinks.json) to the hosted site using the SHA-256 fingerprint from Play Console
   (Test and release > App integrity > App signing), otherwise the app shows a browser address bar.

The icon is a placeholder; replace the files in icons/ with the approved INOWER logo.
