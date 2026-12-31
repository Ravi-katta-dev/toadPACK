# toadPACK

toadPACK is a dark-first, offline-first Android emergency field kit.

## Included

- Offline first-aid, safe-water, fire-safety, and emergency-shelter guides with source links and source-review/access dates; adult choking follows the AHA 2025 algorithm
- In-app Safety sources catalog with online NFPA, Ready.gov, and CDC references; DownloadManager saves PDF/HTML copies for offline viewing
- Library download progress indicators and pause/retry controls for safety references
- Full-text search in ZIM packs that include a full-text index, with an explicit title-search-only fallback and user-importable validated packs
- Persistent article bookmarks that reopen the saved article in its offline pack
- Configurable emergency dialer number (defaults to 112; opens the system dialer for confirmation)
- App-owned Android notification channels for SOS alerts and offline-map download progress, completion, and failures, with Android 13+ runtime permission controls
- Quick Settings `toadPACK Torch` tile for toggling the device flashlight without opening the app

- Ranked, all-term offline guide search with field filters, curated emergency synonyms, highlighted match excerpts, and direct links to matching steps
- Permanent emergency dialer shortcut
- SOS flashlight signal
- Compass with optional true-north correction from the last known location, plus a glanceable locally saved medical card and a quick SOS torch control
- ZIM catalog discovery (live Kiwix OPDS search + curated Field & Medical, Wikipedia Mini/NoPic/Maxi, Wikivoyage, Wiktionary, Appropedia, iFixit collections), `StatFs` free-space preflight, Wi-Fi-only toggle, EWMA speed/ETA progress, Android-managed resumable downloads, and an offline article reader
- Custom HTTPS web page saver (sanitized, script-free HTML snapshots) readable offline in a sandboxed `WebView` and automatically indexed in Offline Answers
- Named MapLibre offline areas with tile-count and approximate storage estimates, duplicate-name checks, resume/retry controls, and an app-owned foreground notification with live progress, completion, and failure alerts so tile downloads can continue while the app is backgrounded
- Online place search through OpenStreetMap Nominatim, plus GPS positioning and imported PMTiles raster region rendering
- Automatic offline question search across bundled guides and ZIM packs, with cleaned source excerpts, citations, and links to the exact offline article; optional LiteRT-LM generation grounded only in retrieved passages, and a no-source refusal
- QR-code Wi-Fi sharing of downloaded ZIM packs, plus in-app QR scanning, pack discovery, byte-progress receiving, and `libzim` validation directly into the Library
- Preparedness plans linking bundled guides, ZIM packs, offline maps, and overlays with readiness tracking, missing-item warnings, and checklists (stored locally on-device)
- User-imported GPX, GeoJSON, and KML map overlays displayed on both MapLibre offline maps and PMTiles raster maps, with independent toggles, legend swatches, and camera-preserving GPS recenter
- Optional timestamped field notes with opt-in last-known coordinates and confirmed delete/clear controls
- Nearby Connections text chat with displayed verification codes, explicit acceptance, and locally saved chat history (up to 500 messages)

## Build

```sh
./gradlew :app:assembleDebug
```

The checked-in wrapper pins Gradle 9.8.2 and verifies its distribution checksum. The Android API 37.1 SDK platform is required. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions is split into three workflows:

- **Android CI** (`.github/workflows/android-ci.yml`) runs on relevant pull requests and pushes to `main`. It validates the bundled guide JSON, runs Android lint and unit tests, and compiles both debug and release variants. It does not receive release signing secrets.
- **APK release** (`.github/workflows/release-apk.yml`) builds for matching `v*` tags or manual runs from `main`. For a manual run, choose `signed-release` and enter the new version tag; the workflow validates it against `versionName`, builds with the checked-in Gradle wrapper, and publishes the signed APK and GitHub Release. Tag runs do the same automatically. Signed releases require the existing signing secrets. Manual `unsigned-artifact` runs need no signing secrets and upload an unsigned APK artifact only; they never create a tag or GitHub Release. The wrapper pins Gradle 9.8.2 and verifies its distribution checksum.
- **CodeQL** (`.github/workflows/codeql.yml`) analyzes Kotlin/Java on pull requests, pushes to `main`, manual runs, and a weekly schedule.

For signed APK releases, add these repository Actions secrets under **Settings → Secrets and variables → Actions**: `KEYSTORE_BASE64` (base64 of the existing release keystore), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`. The keystore must be the same signing key used for the already-installed app; a new key cannot sign an in-place upgrade over an app signed with a different key. Identify the alias with `keytool -list -keystore release.jks`; encode the keystore with `base64 -w 0 release.jks` (or `base64 release.jks | tr -d '\\n'` on macOS). Paste the encoded value directly into the `KEYSTORE_BASE64` secret, never into chat or source control. The release workflow intentionally fails when a secret is missing instead of silently producing an unusable update APK.

The app version is `1.2.0`. Release `versionCode` uses a new high-water base above the former unified workflow's run-number range, then increases with each signed-release workflow run.

## Offline behavior

ZIM packs are downloaded on demand and stored outside the APK. Android `DownloadManager` owns retries and interrupted-download recovery. The reader serves ZIM resources locally through a `WebView` and is designed not to make public article requests.

Search for a place while online, adjust the map bounds, name the area, and download its tiles for offline use. The displayed storage figure is an estimate (actual tile sizes vary). A foreground notification indicates an active map download; Android may still stop long-running work under system restrictions. Place search requires internet access and uses OpenStreetMap Nominatim. You can also import a raster `.pmtiles` archive from device storage to render it offline. Without a GPS fix, the imported map opens at the center and zoom level stored in the archive. Nearby chat requires Google Play services and Bluetooth/Wi-Fi permissions. Chat history is stored locally on the device and can be cleared in the chat screen. QR pack sharing is opt-in, bound to a private local Wi-Fi address, and uses a temporary token URL; receiving devices scan the QR code and download selected ZIM packs directly into the app's Library. Both devices must be on the same Wi-Fi network. QR scanning uses the in-app JourneyApps ZXing Android Embedded scanner (Apache-2.0); no separate QR-scanner app or downloadable Google scanner module is required.

LiteRT-LM models are not bundled. The model picker accepts a `.litertlm` file; a Gemma 3 1B IT LiteRT-LM build is a compatible starting point. Gemma models are governed by the Gemma Terms of Use and must be downloaded separately. Generated answers are disabled for emergency/medical questions and are only attempted when local source text has a matching excerpt.

## License

Because libkiwix is GPL-licensed, this app is planned for GPL-3.0 distribution. MapLibre Native and LiteRT-LM use their upstream open-source licences; Google Play services Nearby is a separate SDK dependency. Guide and map content must retain its source licence and attribution. Gemma model weights use the Gemma Terms of Use and are not covered by the app's licence.

## Safety

Bundled guide steps are reference material, not a substitute for emergency services or professional care. Call the local emergency number for a real emergency.