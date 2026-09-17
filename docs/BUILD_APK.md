# Getting an APK — coming from Expo

With Expo you pushed code and a build server handed you an APK. **The same thing
works here**, and it is the recommended route: the repository already contains
the workflows, so GitHub Actions is your build server. You need no Android
Studio, no Android SDK and no VS Code.

## What is different from Expo

| | Expo (React Native) | This project (Kotlin) |
| --- | --- | --- |
| Build server | EAS (`eas build`) | GitHub Actions, already configured |
| Build command | `eas build -p android` | `./gradlew assembleRelease` (Actions runs it) |
| Config | `app.json` / `eas.json` | `app/build.gradle.kts` |
| Native code | hidden behind Expo | the point of the project — accessibility, notifications, assistant role |
| Local build needs | Node | JDK 17 + Android SDK, **only if you build locally** |

The reason this project is native Kotlin: Expo cannot provide an
`AccessibilityService`, a `NotificationListenerService` or the system assistant
role, and those three are JARVIS.

---

## Route 1 — GitHub Actions (recommended, nothing to install)

### One-time setup

1. Open the repository on GitHub → **Settings → Secrets and variables → Actions**.
2. On the **Variables** tab, add:
   * name `JARVIS_BACKEND_URL`, value `https://your-backend-domain/` (with the
     trailing slash) — see `docs/DEPLOYMENT.md`.
   * only if your backend has **no domain** and uses its own certificate:
     name `JARVIS_ALLOW_USER_CA`, value `true`. Without it the APK trusts only
     the system certificate store and will refuse such a server.

That is enough for a debug APK. For a signed release APK, also create a keystore
once, on any machine with a JDK:

```bash
keytool -genkeypair -v -keystore release.jks -alias jarvis \
        -keyalg RSA -keysize 4096 -validity 10000
# remember the two passwords you type

base64 -w0 release.jks > release.jks.base64   # macOS: base64 -i release.jks -o release.jks.base64
```

Then, on the **Secrets** tab, add four secrets:

| Secret | Value |
| --- | --- |
| `KEYSTORE` | the contents of `release.jks.base64` |
| `KEYSTORE_PASSWORD` | the store password you typed |
| `KEY_ALIAS` | `jarvis` |
| `KEY_PASSWORD` | the key password you typed |

**Keep `release.jks` safe and never commit it.** Lose it and you cannot ship an
update that upgrades an already-installed app — Android will treat the new APK as
a different app.

### Every build after that

**Debug APK** (for testing on your own phone):

* Any push builds it automatically. Go to the **Actions** tab → the
  **Android debug build** run → **Artifacts** → download `jarvis-debug-apk`.
* That is a zip; inside is `app-debug.apk`.

**Release APK + AAB** (what you distribute):

```bash
git tag v0.1.0
git push origin v0.1.0
```

Actions runs the **Android release build**, signs it with your keystore, and
attaches the APK and AAB to a GitHub Release. You can also start it by hand:
Actions → Android release build → **Run workflow**.

### If the build fails

The Android code in this repository has never been compiled — there was no
Android SDK in the environment it was written in (`docs/FEATURE_STATUS.md`
explains this). **Expect the first Actions run to surface real compile errors.**
That is what it is for. Open the failing step, read the first `e: file:///...`
line — it names the file and line — and fix or report it. Do not disable the
step to make the build green (master instruction §50).

---

## Route 2 — building on your own machine, without Android Studio

You need two things: a JDK and the Android command-line tools. No IDE.

### Linux / macOS

```bash
# 1. JDK 17
sudo apt install -y openjdk-17-jdk        # Debian/Ubuntu
brew install openjdk@17                   # macOS

# 2. Android command-line tools
mkdir -p ~/android-sdk/cmdline-tools && cd ~/android-sdk/cmdline-tools
# download the "Command line tools only" zip for your OS from
# https://developer.android.com/studio#command-line-tools-only
unzip ~/Downloads/commandlinetools-*-latest.zip
mv cmdline-tools latest

export ANDROID_HOME=$HOME/android-sdk
export PATH=$ANDROID_HOME/cmdline-tools/latest/bin:$PATH

# 3. Accept licences and install what the project needs
yes | sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"

# 4. Build
cd /path/to/Jarvis
echo "sdk.dir=$ANDROID_HOME" > local.properties
JARVIS_BACKEND_URL=https://your-backend-domain/ ./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

### Windows

Same steps in PowerShell, with `%USERPROFILE%\android-sdk`, and `gradlew.bat`
instead of `./gradlew`:

```powershell
$env:ANDROID_HOME="$env:USERPROFILE\android-sdk"
$env:JARVIS_BACKEND_URL="https://your-backend-domain/"
.\gradlew.bat assembleDebug
```

### All the build commands

```bash
./gradlew test              # unit tests only, no SDK needed for the pure-Kotlin modules
./gradlew assembleDebug     # debug APK
./gradlew assembleRelease   # release APK (falls back to the debug key if unsigned)
./gradlew bundleRelease     # AAB, for Play later
./gradlew clean             # when something is stuck
```

---

## Installing on the phone

**By cable:**

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

**Without a cable:** upload the APK somewhere (your own site — the backend
already serves a download page at `/`, see `JARVIS_DOWNLOAD_URL`), open the link
on the phone, and allow "install unknown apps" for the browser when Android asks.

Debug and release builds have different application IDs (`uz.jarvis.debug` and
`uz.jarvis`), so both can sit on the phone at once.

---

## First run on the phone

JARVIS cannot do anything until the special permissions are granted — they are
not runtime dialogs, the user has to turn them on in Settings:

1. Open JARVIS → **Permission Center**.
2. Microphone → **Allow** (normal dialog).
3. Accessibility → **Open Settings** → Accessibility → Installed apps → JARVIS → on.
4. Notification access → **Open Settings** → allow JARVIS.
5. Digital assistant → **Open Settings** → Default apps → Digital assistant → JARVIS.
6. Contacts / Phone / SMS / Calendar / Location as you need them.
7. **Account** screen → sign in, so the app can reach the backend.
8. Say "Jarvis, open Settings" and watch **Diagnostics** to see the tool calls.

If something does not work, Diagnostics shows the trace of the last runs —
which tool ran, what it returned, and whether the effect could be verified.
