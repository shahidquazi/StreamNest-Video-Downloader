# StreamNest

StreamNest is an original Android media utility. It can analyze and download accessible media links, maintain a local download library, make basic edits, and combine a background clip with a text/voice clip.

## Build

- Android SDK 35
- JDK 17
- Windows: `gradlew.bat assembleDebug`

The build produces ABI-specific debug APKs under `app/build/outputs/apk/debug/` (`arm64-v8a` for current Android phones and `x86_64` for emulators). This delivery is version 1.4, build 5.

## Media engine and licensing

Media extraction uses `youtubedl-android`. Local media processing uses FFmpegKit Maintained's full GPL build. These components are GPL-licensed; review the dependencies' license terms and include the corresponding source and notices when redistributing the combined application. The source project and dependency declarations are included here. The app processes media locally and has no StreamNest server.

Only download or edit videos you own or have permission to use. Supported links depend on each site's access rules and extractor compatibility.

## Implemented

- Paste/share URL, analyze formats, direct best-quality download, progress and local history
- Play, share (including WhatsApp when installed), remove a history record, or delete the actual local file
- Basic editor: trim, rotation, flip, aspect crop, resolution, mute, brightness, contrast, saturation and sharpen
- Layered background composition with independent source selection and separate background/voice audio volume or mute
- Basic rectangular region patch for user-owned/authorized content; original is retained
- App-specific `Download/Video Downloads` folder (Android scoped-storage behavior)
- Optional Android folder-picker destination: finished downloads and exports are copied there while the in-app library copy is kept
- Compact, Comfortable and Spacious layout presets; accent colors

AI detail recovery/upscaling, full multitrack timeline editing, reliable playlist/batch scheduling, subtitle transcription/translation, and a broad codec/container conversion suite are not included in this build.
