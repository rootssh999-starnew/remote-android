# RYUKO REMOTE Android Target

Native Kotlin Android app for the RYUKO REMOTE pairing flow.

## Safety and permissions

- Requests Internet permission only.
- Remains visibly open during pairing.
- Requires the phone owner to approve or decline each HOST pairing request.
- Pairing does not grant screen viewing, touch/input control, or file access.

## Build

Use Android Studio with JDK 17 and Android SDK 35, or use a machine with Gradle 8.9 installed:

```bash
gradle --no-daemon :app:assembleDebug
```

The debug APK is created at:

`app/build/outputs/apk/debug/app-debug.apk`

The GitHub Actions workflow in `.github/workflows/android-build.yml` builds and uploads the APK when changes are pushed to `master`.
