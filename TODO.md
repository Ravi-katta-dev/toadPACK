# Product Roadmap

This roadmap builds on the offline-first guides, ZIM library, maps, sharing, tools, and local answer model. Keep safety content attributed, imported data clearly user-supplied, and personal information on-device unless the user explicitly shares it.

## 1. Trustworthy Offline Answers

- [x] Add a pinned HTML parser and a pure article-text extraction helper.
- [x] Remove scripts, styles, templates, SVGs, iframes, and other non-content nodes before evidence matching or display.
- [x] Prefer recognizable article content (including MediaWiki article containers); fall back to visible body text only.
- [x] Add regression fixtures for script-heavy MediaWiki markup, visible text preservation, and no relevant evidence.
- [x] Redesign Offline Answers with clearable input, loading/count/empty/error states, compact cleaned excerpts, source identity, and virtualized results.
- [x] Keep optional on-device generation and existing medical/emergency restrictions unchanged; keep generation secondary to source discovery.
- [x] Carry ZIM filename and article path in each result and open the exact cited article in the offline Reader.

## 2. ZIM Import and Real Progress

- [x] Build one shared SAF-based ZIM importer, accessible from Library and Offline Answers.
- [x] Copy to a same-directory temporary `.part` file and report actual bytes copied; use indeterminate progress when total size is unknown.
- [x] Validate the staged file by opening it with libzim, then safely promote it to a sanitized, collision-safe `.zim` name (case-preserving to match tests).
- [x] Dispose native handles and clean up temporary files on all failures/cancellation; do not replace an existing valid pack until validation succeeds.
- [x] Preserve readable title-only packs and disclose their limited search capability.
- [x] Show imported packs in Library and make them immediately available to Offline Answers.
- [x] Show real DownloadManager byte counters for ZIM and safety-reference transfers; show a percentage only when a valid total is known.
- [x] Keep MapLibre map progress based on actual completed/required resources; avoid invented totals.
- [x] Add collision/promotion and cleanup unit tests (`validateAndPromoteZim`), plus filename safety and known/unknown-size progress tests.
- [ ] Add instrumented native `libzim` archive-validation test on an Android device/emulator.

## 3. Preparedness Plans

- [x] Add stable IDs to bundled guide records.
- [x] Define locally stored household/trip plans containing guide IDs, ZIM pack names, offline map region names, overlay IDs, emergency contacts, and checklist state.
- [x] Build a plan editor and an offline-readiness dashboard showing missing items and actual storage use.
- [x] Handle deleted/missing referenced packs, maps, or routes without losing the rest of a plan.
- [ ] Plan export (on hold pending PDF/DOCX/MD format decision); never auto-share contacts, coordinates, medical data, or plan contents.

## 4. GPX and Map Overlays

- [x] Define one validated overlay model for points, lines, and polygons, display metadata, source, and update date.
- [x] Render overlay layers in both downloaded offline maps and PMTiles maps.
- [x] Import GPX tracks/waypoints and GeoJSON/KML hazard or resource layers into app-managed storage.
- [x] Validate file size, coordinate ranges, geometry, and feature count; report malformed-file errors safely.
- [x] Add independent layer toggles, a legend, source/date labels, readable contrast, and TalkBack descriptions.
- [x] Let preparedness plans reference imported routes and overlays.
- [x] Mark routes and overlays as user-provided references, never as verified evacuation guidance.
- [x] Preserve user camera position when GPS updates arrive; provide an explicit recenter action.

## 5. Field Notes and User Controls

- [x] Add optional time-stamped field notes with coordinates only when explicitly enabled.
- [x] Add clear/delete controls with confirmation for plans, field notes, medical details, and chat history.
- [ ] Add explicit export/save-as controls (on hold pending PDF/DOCX/MD format decision).
- [x] Keep personal data local by default.

## 6. Accessibility and Reliability

- [ ] Review TalkBack labels, touch-target sizes, contrast, large-font scaling, keyboard/IME behavior, landscape layouts, and compact screens across all pages on device.
- [x] Add the Gradle wrapper pinned to the tested Gradle version (`9.8.2`) and align Android CI to run `./gradlew`.
- [x] Document the Android API 37.1 SDK requirement and use the same build/test/lint tasks in CI.
- [x] Keep SDK paths machine-local; never commit `local.properties`.

## Verification Gates

- [x] Unit-test article extraction, evidence refusal, import filename/progress/promotion/cleanup helpers, plan readiness, malformed/valid overlays, and field notes.
- [ ] Run `./gradlew :app:testDebugUnitTest` (in GitHub Actions CI).
- [ ] Run `./gradlew :app:lintDebug` (in GitHub Actions CI).
- [ ] Run `./gradlew :app:assembleDebug :app:assembleRelease` (in GitHub Actions CI).
- [ ] Manually verify script-heavy ZIM content, title-only packs, valid/invalid imports, real transfer progress, exact-article opening, both map renderers, plan readiness with missing content, and accessibility on compact screens.
