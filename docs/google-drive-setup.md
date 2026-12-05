# Google Drive backup: one-time Google Cloud setup

The app asks Google for the `drive.file` permission (only files the app creates). Google only allows this for an
app that is registered in a Google Cloud project. No client ID or secret goes into the code: Google recognises
the app by its **package name + signing certificate SHA-1**. Until this setup is done, "Sign in with Google"
shows an error.

## 1. Project and Drive API
1. Open https://console.cloud.google.com/ and sign in with the account that owns the app.
2. Create a project, e.g. `PrintScan Pro`.
3. **APIs & Services → Library → Google Drive API → Enable.**

## 2. OAuth consent screen (Google Auth Platform)
1. **APIs & Services → OAuth consent screen** (or *Google Auth Platform → Branding*).
2. User type **External**. App name `PrintScan Pro`, support e-mail, app logo (optional: `play-store/icon-512.png`).
3. App home page and **privacy policy URL**: where `play-store/privacy-policy.html` is published.
4. **Data access / Scopes → Add** `https://www.googleapis.com/auth/drive.file` (a *non-sensitive* scope, so no
   security assessment is needed).
5. While the app is in **Testing**, only the test users you add can sign in (add your own Gmail).
   Choose **Publish app** when releasing; Google may ask to verify the branding (name, logo, privacy policy, domain).

## 3. Android OAuth clients (one per signing key)
**APIs & Services → Credentials → Create credentials → OAuth client ID → Android**, package `app.uprint.android`:

| Client | Used by | SHA-1 |
|---|---|---|
| Debug | `github` debug build (the phone used for testing) | `D2:CA:30:D8:45:67:8E:55:F8:2E:E1:50:40:6D:F5:D3:D6:F8:7E:12` |
| Upload / release key | GitHub release APK (and Play internal sharing) | `3B:CA:05:0B:73:48:52:1D:C8:50:AE:42:3B:4A:A1:CB:E7:24:70:DE` |
| Play app signing key | Every APK installed from Google Play | Play Console → *Test and release → App integrity → App signing* → SHA-1 |

The Play app signing SHA-1 only exists after the first upload to Play Console; add that client then.
These SHA-1 values are public fingerprints, not secrets.

The debug SHA-1 belongs to this PC's `~/.android/debug.keystore`; a different PC has a different debug key.

## 4. Test
Install the build, open **Settings → Google Drive backup → Sign in with Google**, pick the account and allow.
Scan a document: with "Only on Wi-Fi" on, it uploads when the phone is on Wi-Fi. "Back up now" uploads immediately
over any connection. A `PrintScan Pro` folder appears in https://drive.google.com.
