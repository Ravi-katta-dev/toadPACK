# toadPACK

toadPACK is a dark-first, offline-first Android emergency field kit.

## Included

- Searchable, source-attributed offline emergency guides
- Permanent emergency dialer shortcut
- SOS flashlight signal
- Compass and locally saved medical information card
- ZIM catalog discovery, Android-managed resumable downloads, and an offline article reader
- Local GPS/MapLibre baseline and PMTiles-region integration path
- Source-grounded offline answers that cite bundled guides or return no source found
- Wi-Fi HTTP sharing of downloaded ZIM packs

## Build

```sh
gradle :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions installs Android API 37.1 preview and builds the app on pushes to `main` and manual runs.

## Offline behavior

ZIM packs are downloaded on demand and stored outside the APK. Android `DownloadManager` owns retries and interrupted-download recovery. The reader serves ZIM resources locally through a `WebView` and is designed not to make public article requests.

## License

Because libkiwix is GPL-licensed, this app is planned for GPL-3.0 distribution. Guide and map content must retain its source licence and attribution.

## Safety

Bundled guide steps are reference material, not a substitute for emergency services or professional care. Call the local emergency number for a real emergency.