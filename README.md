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

\

Bundled guide steps are reference material, not a substitute for emergency services or professional care. Call the local emergency number for a real emergency.
