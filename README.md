# MusicTrimmer

A small Android starter project for an app that will search a permitted music catalog, let you choose a section, and save that audio clip.

## Example app

The current app is a minimal Java screen. It confirms that the Android project can compile; music search, audio trimming, and file export are not implemented yet.

## Build with GitHub Actions

Push a commit to `main`, open a pull request targeting `main`, or run **Android build** from the Actions tab. The workflow builds a debug APK and uploads it as the `musictrimmer-debug-apk` artifact for 14 days.

The workflow uses JDK 17, Android SDK 36, Gradle 8.13, and caches Gradle dependencies between runs. Open the completed workflow run and download the artifact to get `app-debug.apk`.
