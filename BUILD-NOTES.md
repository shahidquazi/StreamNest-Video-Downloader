# StreamNest 1.5 source draft

Build attempted with `./gradlew :app:assembleDebug`; blocked by DNS failure downloading Gradle 8.11.1. Android SDK 35 also absent. No compiled APK or on-device verification. Source edits are uncompiled.

Public copies use MediaStore Movies/Downloaded Videos (Music/Downloaded Videos for audio), not the unrestricted internal-storage root. Private originals are retained for editing, and public copies are independent; deleting a private record does not delete its public copy. Existing private downloads are not automatically migrated. On Android versions below 29 public publishing is not implemented. External folder choice is an additional copy. Remote preview requires fetching media into cache before playback. The original Android settings UI is retained. Device UI, playback, download, export, signing and upgrade compatibility need testing.

Build with JDK 17, Android SDK 35, network access and `gradlew.bat :app:assembleDebug` on Windows or `./gradlew :app:assembleDebug` on Linux. Use the arm64-v8a output on the Realme GT 6T. An in-place upgrade requires the signing key used for the installed APK.
