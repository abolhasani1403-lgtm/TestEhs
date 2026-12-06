# EAD — Clock & Stopwatch

EAD is an Android app wrapping the approved clock/stopwatch interface in a lightweight native Android shell.

## Features
- Analog and digital local clock with date.
- Analog and digital stopwatch.
- Start, stop, reset, and lap controls.
- Dark metallic interface with gold and silver accents.
- No internet permission is required.

## Build APK on GitHub
Every push to `main` starts the **Build EAD APK** workflow. You can also start it manually:

1. Open the repository's **Actions** tab.
2. Select **Build EAD APK**.
3. Choose **Run workflow** if you want to trigger a build manually.
4. Open the completed workflow run and download the **EAD-debug-APK** artifact.

The generated file is `app-debug.apk`. This is a debug-signed APK intended for testing and direct installation. A production release should be signed with a private release keystore.

## Local build
Requires JDK 17 and Gradle 8.9:
```bash
gradle assembleDebug
```
APK output: `app/build/outputs/apk/debug/app-debug.apk`.
