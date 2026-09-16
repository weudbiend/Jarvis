# Building JARVIS

The project builds from the command line; Android Studio is optional
(README §42).

## Requirements

* JDK 17
* Android SDK with platform 34 and build-tools 34 (`sdkmanager "platforms;android-34" "build-tools;34.0.0"`)
* Go 1.23 for the backend
* A physical Android device — accessibility, notifications and the assistant
  role cannot be exercised properly on an emulator (README §60)

## Android

```bash
cp local.properties.example local.properties   # point sdk.dir at your SDK
./gradlew test                                 # unit tests
./gradlew assembleDebug                        # debug APK
./gradlew assembleRelease                      # release APK
./gradlew bundleRelease                        # release AAB
```

Outputs land in `app/build/outputs/`.

Point the app at a backend with `JARVIS_BACKEND_URL` at build time:

```bash
JARVIS_BACKEND_URL=https://api.example.com/ ./gradlew assembleDebug
```

### Release signing

Never commit a keystore (README §44). Provide the material through environment
variables — which is what CI does — or through a git-ignored
`keystore.properties`:

```properties
storeFile=/absolute/path/release.jks
storePassword=…
keyAlias=jarvis
keyPassword=…
```

Environment variables take precedence: `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, `KEY_PASSWORD`. With none of them present, `assembleRelease` falls
back to the debug key and says so, so local smoke tests still work.

## Backend

```bash
cd backend
cp .env.example .env    # set JARVIS_JWT_SECRET (openssl rand -hex 32)
docker compose up postgres redis -d
make run
make test
```

## First run on a device

1. Install the APK (`adb install -r app/build/outputs/apk/debug/app-debug.apk`).
2. Open JARVIS → Permission Center, and grant, in this order:
   * Microphone (runtime dialog)
   * Accessibility → Settings → Accessibility → Installed apps → JARVIS
   * Notification access → Settings → Notifications → Device & app notifications
   * Digital assistant → Settings → Apps → Default apps → Digital assistant app
   * Contacts, Phone, SMS, Calendar and Location as you need them
3. Sign in on the Account screen so the app can reach the backend.
4. Say "Jarvis, open Settings" and watch the Diagnostics screen to see the tool
   calls as they run.

## Testing what this environment could not

The Android modules were written but not compiled here — the container has no
Android SDK, and Google's Maven repository is not reachable from it. Before
trusting a build:

```bash
./gradlew test assembleDebug
```

and run the device checklist above.
