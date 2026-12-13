# HealthExport

A personal Android app that exports health data from Health Connect to CSV files in your own Google Drive.

It reads steps, heart rate, weight, blood pressure, sleep, exercise and blood oxygen, summarises them, and writes one CSV per metric to a `HealthExport data` folder in Google Drive. It runs once a day at a time you set, and on demand. It uses the `drive.file` scope, so it sees only the files it created. There are no servers, analytics or third-party services.

- Homepage: https://hisroyalredness.com/healthexport/
- Privacy policy: https://hisroyalredness.com/healthexport/privacy.html

## Layout

- `App/` — the Android app (Kotlin, Jetpack Compose, WorkManager). `App/app/src/main/java/nz/home/healthexport/core/` holds the pure CSV, row-building, merge and scheduling logic, which is unit tested.
- `Site/` — the homepage and privacy policy, published to GitHub Pages by `.github/workflows/pages.yml`.

## Building

The build runs in Docker, so no Android Studio or SDK is needed:

```powershell
App/build.ps1
```

This builds the image in `App/docker/` (JDK 17, Android SDK 36, Gradle 8.14.3), runs the unit tests and writes a signed APK to `App/dist/`. On first run it creates a release signing key in `App/signing/`, which is not committed. Google Drive sign-in needs an Android OAuth client registered for package `nz.home.healthexport` with that key's SHA-1, which the build prints.

`App/install.ps1` installs the APK on a phone over wireless debugging.

## Licence

Public domain, under the Unlicense. See `LICENSE`.
