# PrintScan Pro 1.9.6 (project: UniversalPrint)

Ad-free document scanner + printer: ML Kit document scanner (Google Play services), offline-first in-app printing (Wi-Fi/LAN, Wi-Fi Direct, USB OTG, Bluetooth SPP) aur real Android PrintService. App ka naam 1.3.0 se "PrintScan Pro" hai; package id `app.uprint.android` wahi hai taake purani installs update ho sakein, aur GitHub release asset ka naam `UniversalPrint-<ver>-github.apk` hi rehta hai (updater isi naam ko dhoondta hai). **Debug APK build ho chuka hai. Kisi physical printer ki compatibility abhi verified nahin hai.**

## 1.9.6 mein naya

- **Share-to-App chooser (`ACTION_SEND` + `ACTION_SEND_MULTIPLE`):** WhatsApp/Gallery se 1 ya kai photos/PDFs share karne par ab **Save to My scans**, **Save & edit (crop / clean)**, ya **Print** ka choice milta hai.
- **Better Scan & Import flow:** scan complete hone par seedha Document Detail khulta hai; Home → Import se PDF pick karne par bhi Save / Edit / Print choice milta hai; Home search pill tap karne par search field auto-focus hota hai.
- **Restore original photo + system camera fallback:** auto-clean se pehle ki untouched scan PDF mehfooz rehti hai aur **Edit scan → Restore original photo** se kabhi bhi wapis aa sakti hai; Play services scanner unavailable ho to system camera fallback.
- **Compress PDF presets & page resize:** `Balanced`, `< 1 MB`, aur `< 300 KB` (HEC/job portal limits ke liye) + **Resize pages** (`A4` / `Letter` / `Legal`), dono Document Detail aur Tools tab mein.
- **QR & barcode scanner + Offline translation:** Tools tab mein Play Services QR/barcode scanner (no camera permission) aur OCR bottom sheet ke andar on-device translation (`EN ↔ UR / AR / HI / BN`).
- **Audit fixes & polish:** lossless PDFBox page/watermark/page-number ops, bounding-box searchable PDF, smooth background EditScan preview + **Apply to all pages**, SyncEngine v2 (content digest + sidecars + path safety), hardware-backed `BiometricPrompt` Vault unlock, PrinterStrip status dot fix, sectioned Export bottom sheet, aur stronger Auto crop (table/4-corner) + `1×–5×` pinch zoom & corner magnifier loupe.

## 1.9.5 mein naya

- **Automatic clean-up on every scan, import and print (on by default):** every new camera scan (including ML Kit scanned PDFs, cleaned page by page at 220 DPI), imported paper photo, ID card copy and printed photo is cleaned with no extra step — angled paper photos are straightened first, shadows/uneven light removed, tinted paper becomes pure white (#FFFFFF), faint text darkened and soft pages sharpened, while coloured stamps/signatures keep their colour. Colourful (non-paper) photos are left untouched and failed clean-up leaves the original file intact. Manual Magic Color / Original / Clean / Gray / B&amp;W / Faded ink / AI 4x still work in Edit scan, and Settings → **Auto clean scans &amp; photos** turns automatic cleaning off (starts from the original photo). Works for direct image printing, Pictures → PDF and the print preview.
- **Magic Color filter + Auto crop** in Edit scan, plus 4-corner perspective correction and live sliders.
- **Faded ink recovery:** automatic mode detects thin, isolated faint pencil/ballpoint strokes and strengthens only those pixels (the rest of the page stays bright white); Faded ink remains available as a whole-page manual filter in Edit scan and ID card. Missing text is never invented; verify dates and amounts.
- **In-app "How to use" guide (English & Urdu):** complete guide to every feature — scanning with auto clean, fixing wrong edges in Edit, Magic Color / Faded ink / AI 4x, clean printing, ID card, folders, OCR/export, markup and PDF tools, printers, backup/privacy, quick fixes. Open from the `?` button on Home, Tools or Settings; Edit scan also has a short help dialog and live filter explanation.
- **Export & PDF tools:** Word (.docx) and CSV export, PDF watermark, page numbers, book-spread split, extract/split pages, long-image JPG; area OCR and smart file names; subfolders and a 30-day Recycle bin.
- **Much smaller app:** removed the OpenCV native library, arm64-v8a only — release APK is about 42 MB instead of 246 MB.

## 1.9.0 mein naya

- **Pictures se PDF:** Import se ek saath kai pictures chunein (bank screenshots, receipts, documents ki photos) to har picture ka ek A4 page ban kar ek PDF My scans mein save ho jati hai.
- **Dark pages ka print fix:** kaale background wale pages (dark-mode screenshots, receipts) print ke waqt khud invert ho jate hain, is liye poora page kaala print nahi hota aur ink zaya nahi hoti. Har page alag check hota hai aur safaid pages bilkul waise hi rehte hain; Print settings mein Dark pages: Auto / Invert / As is.

## 1.8.1 mein naya

- Naya AMOLED design: pure black dark theme, off-white light mode aur Settings mein System/Light/Dark switch.
- Hairline card borders, pill status badges, smoother progress bars aur behtar contrast/text readability.

## 1.8.0 mein naya

- **E-signature:** signature pad (black/blue ink), multiple signatures saved on the phone, place/drag/resize/delete one on any page in Document Detail, then flatten it into the PDF.
- **PDF markup:** pen and highlighter strokes plus text boxes (English and Urdu) with undo/redo before saving the page.
- **Accessible editing:** every placed signature or text item can be selected from a chip and moved/resized with sliders (keyboard and TalkBack friendly), not only by dragging.
- Hardware compatibility matrix template for HP/Canon/Epson/Brother across IPP, RAW, LPD, eSCL, USB and Bluetooth (`docs/compatibility-matrix.md`); every row stays UNVERIFIED until paper output is confirmed.

## 1.7.0 mein naya

- ID card screen par **image clean-up** options: Original, Clean (default), Gray, B&W aur **AI 4×**. AI on-device Real-ESRGAN (LiteRT, free, offline) se dhundhli photo saaf karta hai; kuch upload nahin hota. Card sides ab ~600 dpi (2000 px) tak mehfooz hoti hain.

## 1.6.2 mein naya

- My scans mein saved ID card templates ab **editable** hain: Edit par tap karke layout, size ya copies badal kar dobara save karein (purani template nayi se replace ho jati hai).

## 1.6.1 mein naya

- Bheji hui IPP job ko printer par hi cancel karna ("Cancel on printer" print screen par, aur Android ke print dialog ke Cancel se bhi).
- Android ke native print dialog mein printer ki apni media sizes (A4, Letter, Legal, A3...) ab offer hoti hain.

## 1.6.0 mein naya

- eSCL (AirPrint/Mopria) network scanners se seedha scan, phir print ya save; scanner auto-detect hota hai.
- IPP `media-supported` se paper sizes, aur home screen par live printer state (ready/printing/stopped + reason).
- Naya home layout (bada Print card, Scan/ID-card/My scans tiles) aur HP JetDirect detection fix.

## Build

JDK 17 aur Android SDK platform 36 install karein. `local.properties` mein apne SDK ka path set karein, ya `ANDROID_HOME` dein. Wrapper included hai aur Gradle 8.9 distribution checksum pinned hai.

```sh
./gradlew :core:test :app:assemblePlayDebug :app:lintPlayRelease
# Debug APK: app/build/outputs/apk/play/debug/app-play-debug.apk
./gradlew :app:bundlePlayRelease      # Google Play AAB (signed if keystore.properties exists)
./gradlew :app:assembleGithubRelease  # GitHub APK with self-update from GitHub Releases
```

Do flavors hain: `play` (Google Play; updates Play ke zariye) aur `github` (GitHub Releases se in-app update). Play upload aur GitHub updates ka tareeqa: [Play Store release guide](docs/play-store-release.md).

Build ke waqt internet dependencies/SDK download ke liye chahiye; installed app ko internet/cloud service ki zaroorat nahin, sirf printer tak network access chahiye. APK Android 8.0+ ke liye hai. Managed Cloud proxy ke setup details technical audit mein hain; project mein machine-specific proxy/CA paths hardcode nahin kiye gaye.

## Phone par pehla test

App → Add by IP → current printer IP aur driver configure → Save → Print… → Use built-in 2-page test → Print. HP LaserJet 3390 ka pichla IP `192.168.10.24` configurable example hai. Tafseel: [Android-only HP3390 workflow](docs/hp3390-android-test.md).

System menu ke liye Home → Enable Android Print Service. Native Android Print menu mein saved printer select karein.

## 1.1.0 mein naya

- Print preview (wahi black & white raster jo printer ko jata hai), page selection (`1-3, 5`), printer edit, print history
- Urdu zuban (RTL), dark mode, Android 12+ dynamic colors, adaptive icon, pehli dafa ki guide
- Ijazat (opt-in) ke saath gumnam usage data: offline queue, online hone par upload (sirf agar `analyticsUrl` set ho), Settings mein view/export/delete
- GitHub Releases se auto-update (`github` flavor), Google Play in-app updates (`play` flavor)
- Fixes: kharab saved data par crash, back button app band karta tha, photo EXIF orientation, discovery mein printers chhoot jana, Print Service background crash, app khuli ho to share ki hui file ka gum ho jana
- Play ready: target API 36, release signing, R8 minify, sirf en/ur locales

## Implemented scope

- Retained PCL5/PJL, PostScript, PackBits, ASCII85, dithering, RAW TCP aur LPD engine.
- Partial/uncertain transmission ke baad automatic resend band; proven pre-submission failure par hi next transport. Cancellation, deadlines aur spool/input limits.
- Configurable IP/hostname, RAW/LPD ports, queue, IPP URI, manual driver aur language selection. Unknown brand/model par silent PCL selection nahin.
- Modular driver registry. Experimental IPP Get-Printer-Attributes/Print-Job aur PWG Raster sgray_8 at advertised 300dpi, monochrome/simplex. Genuine PostScript/PCL languages bhi advertised IPP path use kar sakti hain.
- PrintService live saved-printer discovery/removal, capabilities, state tracking, PDF jobs, status/progress, range mapping aur cancellation.

## Verification aur limitations

Asal ZIP ke 18 tests independent copy par pass huay aur asal Android source bhi tool setup ke baad build hua. Updated project ke actual tests aur Android runtime results [current verification report](docs/verification-report.md) mein hain. Historical report ko current results na samjhein.

IPP Everywhere certification, universal brand compatibility, physical printing success, USB/Bluetooth/Wi-Fi Direct aur proprietary host-based printer languages ka dawa nahin. IPP remote job tracking/Cancel-Job aur color/duplex PWG baqi hain. RAW "Sent" paper output prove nahin karta.

- [Technical audit](docs/technical-audit.md)
- [Compatibility roadmap](docs/compatibility-roadmap.md)
- [HP3390 phone workflow](docs/hp3390-android-test.md)
- [Verification report](docs/verification-report.md)

## Additional checks

```sh
./gradlew :core:generateSamples
python3 scripts/validate-pwg.py  # host libcups.so.2 required; APK mein include nahin
./gradlew :app:assembleDebugAndroidTest
# Instrumentation: enable service on a test emulator, then run connectedDebugAndroidTest.
# Native test Print menu kholta hai aur sirf localhost mock printer ko data bhejta hai.
```

Original supplied samples aur historical design/licensing notes preserve kiye gaye hain. Naye generated samples `core/build/generated-samples/` mein bante hain; supplied samples overwrite nahin hote.
