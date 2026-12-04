# Google Play par upload — step by step

Sab kuch tayyar hai. Yeh guide batati hai ke Play Console mein kya bharna hai.

## 0. Jo files tayyar hain

| Cheez | Jagah |
|---|---|
| **Upload ke liye AAB** (signed) | `app/build/outputs/bundle/playRelease/app-play-release.aab` |
| App icon 512×512 | `play-store/icon-512.png` |
| Feature graphic 1024×500 | `play-store/feature-graphic-1024x500.png` |
| Store listing text (English + Urdu) | `play-store/store-listing.md` |
| Privacy policy | `play-store/privacy-policy.html` |
| Upload signing key (**backup lazmi**) | `J:\UniversalPrint-v03-verification\release-keys\` |

AAB dobara banane ke liye:
```sh
./gradlew :app:bundlePlayRelease
```

## 1. Sirf ek dafa: zaroori kaam

1. **Privacy policy online karein.** `play-store/privacy-policy.html` mein `[CONTACT EMAIL]`, `[DEVELOPER NAME]`, `[EFFECTIVE DATE]`, `[SERVER ADDRESS]`, `[RETENTION]` bharein, phir isay kisi public URL par rakhein (masalan GitHub Pages ya Google Sites). Play ko URL chahiye.
2. **Signing key ka backup** lein: `release-keys` folder (jks + password) USB aur private cloud par. Kabhi GitHub par upload na karein.
3. **Package name** `app.uprint.android` hai. Pehli upload ke baad yeh **kabhi nahi badal sakta**. Badalna ho to upload se pehle `app/build.gradle.kts` mein `applicationId` badlein.

## 2. Play Console mein app banayein

play.google.com/console → **Create app**
- App name: `Universal Print` · Default language: English (United States) · App · Free
- Declarations tick karein.

> **Naye personal developer account ke liye shart:** production se pehle **Closed testing** mein kam az kam **12 testers** ko **14 din** tak app chalani padti hai. Isliye pehle "Testing → Closed testing" track mein yahi AAB upload karein, testers ki email list dein, 14 din baad Production ke liye apply karein. Organization account par yeh shart nahi hai.

## 3. "Set up your app" ke jawab

| Section | Jawab |
|---|---|
| Privacy policy | Aapka privacy policy URL |
| App access | All functionality available without special access (login nahi hai) |
| Ads | **No**, app contains no ads |
| Content rating | Questionnaire: Category **Utility/Productivity/Communication/Other** → sab sawalon ka jawab **No** → rating "Everyone / 3+" |
| Target audience | **18+** (ya 13+). "Appeals to children": No |
| News app | No |
| COVID-19 / Health / Financial / Government | No / None |
| Data safety | Neeche section 4 |
| Advertising ID | **No**, app does not use advertising ID |

## 4. Data safety form

### Abhi wali AAB (server URL ke baghair)
Is build mein `analyticsUrl` set nahi, is liye **koi data phone se bahar nahi jata** (sab on-device). Play ki definition mein yeh "collected" nahi hai.
- Does your app collect or share any of the required user data types? → **No**
- (Is surat mein bhi app ke andar consent screen hai; koi harj nahi.)

### Agar aap apna server lagayein (`-PanalyticsUrl=https://...`)
- Collect: **Yes** · Share: **No**
- Encrypted in transit: **Yes** (HTTPS lazmi)
- Users can request deletion: **Yes** (in-app delete + email)
- Data types aur un ke jawab:

| Play data type | Collected | Optional? | Purpose |
|---|---|---|---|
| App activity → App interactions | Yes | Optional (consent) | Analytics, App functionality |
| App info and performance → Diagnostics (error types) | Yes | Optional | Analytics |
| Device or other IDs (random app install ID) | Yes | Optional | Analytics |

Location, personal info, files/docs, contacts, photos: **Not collected**.
Har data type par "Is this data processed ephemerally?" → No.

## 5. Store listing
`play-store/store-listing.md` se copy karein. Graphics upload karein. **Screenshots** apne phone se lein (kam az kam 2): Home, Print preview, Add printer, History, Settings (Urdu).

## 6. Release
Testing (ya Production) → **Create new release** → Play App Signing: **Use Google-generated key (recommended)** → `app-play-release.aab` upload → Release notes (store-listing.md mein) → **Review release** → **Start rollout**.

## 7. Agla update kaise bhejein
1. `app/build.gradle.kts` mein `versionCode` +1 (5 → 6) aur `versionName` (1.1.0 → 1.1.1).
2. `./gradlew :app:bundlePlayRelease`
3. Play Console → Production → Create new release → nayi AAB upload → Rollout.
4. Users ko Play khud update deta hai. App ke andar bhi Play In-App Update screen aati hai (`PlayUpdates.kt`).

## Do build versions

| Flavor | Kis ke liye | Updates | Command |
|---|---|---|---|
| `play` | Google Play | Google Play (in-app update screen) | `./gradlew :app:bundlePlayRelease` |
| `github` | GitHub se direct APK | GitHub Releases se khud check, download, install | `./gradlew :app:assembleGithubRelease` |

Play policy app ko Play ke bahar se khud update hone ki ijazat nahi deti, is liye GitHub updater aur `REQUEST_INSTALL_PACKAGES` permission sirf `github` flavor mein hai (`app/src/github/AndroidManifest.xml`).

## GitHub updates set up karna

1. Repo: https://github.com/Muhammadusamataj/universal-print-services (public hona lazmi; private repo ki releases app nahi parh sakti).
2. Root `gradle.properties` mein `githubRepo=Muhammadusamataj/universal-print-services` set hai.
3. `./gradlew :app:assembleGithubRelease` → `app/build/outputs/apk/github/release/app-github-release.apk`
4. GitHub → Releases → **Draft a new release** → Tag `v1.1.1` (versionName jaisa) → APK ka naam **bilkul** `UniversalPrint-1.1.1-github.apk` rakh kar attach karein → Publish. (Naam ka yeh format zaroori hai: GitHub API busy ho to app isi naam se APK dhoondhti hai.)
   Command se: `gh release create v1.1.1 UniversalPrint-1.1.1-github.apk --title "Universal Print 1.1.1" --notes "..."`
5. Users ki app din mein do dafa check karti hai. Naya version mile to "Update available" dikhata hai → download → Android ki install screen.

Shartein: release **draft/pre-release na ho**; APK **usi key se sign** ho (warna Android update reject karega); tag ka version installed se bara ho.

## Usage data server (optional)
```sh
./gradlew :app:bundlePlayRelease -PanalyticsUrl=https://your-server.example/collect
```
Server ko JSON POST milta hai: `{install_id, app_version, android_sdk, device, locale, events:[{event, ts, props}]}`. 2xx jawab par app bheje gaye records mita deti hai. Server set karne ke baad Data safety form (section 4) update karna lazmi hai.
