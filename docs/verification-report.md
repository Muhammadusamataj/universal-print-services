# UniversalPrint — current verification report

Date: 2026-11-11. Yeh report is takeover mein **asal execute huay** checks ko record karti hai. Purana `test-report.md` historical hai.

## Natayij

| Check | Result | Is se kya prove hota hai |
|---|---|---|
| Asal ZIP ka independent baseline | **18 JVM tests PASS; Android debug build PASS** | Purana core test claim reproduce hua; Android source tools setup ke baad compile hota tha |
| Updated core suite | **36 tests PASS; 0 failures/errors/skips** | PCL/PS, media/copies, encoders, RAW/LPD/IPP mocks, fallback safety, deadlines, cancellation, page ranges aur driver selection |
| Android API 30 software emulator | **4 instrumentation tests PASS** | Native Print menu discovery/submission, band rendering, printer persistence, one-inch native PDF scale |
| Updated APK build / Android lint | **BUILD SUCCESSFUL; 0 lint errors** | Source Android APK mein compile/package hua; 6 dependency-update warnings aur 1 state-boxing information note baqi hain |
| APK signature / installation | **v2 signature verifies; emulator installation Success** | Installable debug APK; debug signing certificate, production release signing nahin |
| Supplied PostScript sample | **Ghostscript exit 0** | Independent interpreter ne PS accept kiya; physical printer emulation prove nahin hoti |
| Supplied HP/generic PCL samples | **Independent Python decode PASS** | Dono mein 2 pages; har decoded row supplied PS raster ke intended inset crop se match |
| Updated PostScript output | **Ghostscript exit 0; 2 rendered PNG pages** | Encoder changes ke baad bhi independent PS interpretation valid |
| New PWG Raster output | **libcups decode PASS; every pixel compared** | Dono 2480x3508 sgray_8 pages standard decoder ne parhay aur source se match kiye |
| Physical HP LaserJet 3390 / koi aur printer | **NOT TESTED** | Paper output, firmware emulation aur mechanical margins ka koi verified claim nahin |

## Android tests ki exact hadd

`PrintingInstrumentedTest` mein:

1. `nativePdfKeepsOneInchScaleWithoutAddingMarginsAgain`: 72pt rectangle Android PDF renderer se ~300 dots wide aur correct origin par aaya; service PDF par extra margin shrink hata diya gaya.
2. `storePersistsConfigurablePortsAndPostscriptSelection`: custom IP, RAW/LPD ports, queue aur explicit PS language DataStore mein round-trip huay.
3. `pdfBandsRenderTwoPagesWithCorrectPolarityAndCleanup`: phone-generated two-page PDF render hui; distinct page content, white safety border aur cancellation verified.
4. `nativePrintMenuDiscoversSavedPrinterAndSubmitsTwoPages`: service enable karke **real Android Print UI** kholi; saved printer discover/select hua; print action ke baad localhost TCP mock ko PJL/PCL ke **2 pages** milay. Is test mein physical printer ya PC-to-printer job use nahin hui.

Emulator x86_64 API 30, software acceleration (`/dev/kvm` available nahin tha). Pehle cold boot mein System UI slow/ANR dialog aya. Pehla native-test attempt test server ke cleanup exception se fail/crash hua; mock ko cancellation-safe aur zero-byte port probes ko ignore karne wala banaya. Corrected suite ne `OK (4 tests)` diya. Initial failed attempt ka log bhi preserve hai. Isay real handset, API 35 runtime, OEM spooler, native cancellation UI, native page-range UI ya IPP hardware test na samjhein.

## Core regression coverage

- Proven NOT_SENT failure par sirf next transport; same transport automatic retry nahin.
- Failing write se pehle progress callback na milne par bhi UNKNOWN result resend nahin hota.
- LPD final ACK gum hone par uncertain delivery; queue rejection/injection aur closed ports covered.
- RAW stalled write whole-transfer deadline se abort; cancellation transfer aur drain dono mein propagate.
- Last rendered page ke callback par cancellation bhi network send rok deti hai; spool cleanup verified.
- A4, Letter, Legal ke PCL paper codes/dimensions aur PS PageSize; copies 3; invalid copies/dimensions reject.
- Full vs compact PDF page-range mapping, overlapping ranges deduplicate, mismatched count refuse.
- PWG header, pixel polarity, multi-page stream, copies aur unsupported duplex refusal.
- IPP advertised-format/resolution preflight, document streaming once, malformed responses, unsupported format, URI validation aur rejected response par no resend.
- Unknown model ka automatic arbitrary PCL selection current detect() path mein nahin hota.

## Build aur environment

- Gradle wrapper 8.9, AGP 8.7.3, Kotlin 2.2.21 with the Compose compiler plugin 2.2.21 (Compose BOM 2024.10.01).
- Temurin JDK 17; compile/target SDK 36, min SDK 26.
- The results above were recorded at the takeover date (2026-11-11). The toolchain has since been upgraded; rerun the commands below for current results.
- Ghostscript 10.05.1; host system libcups independent decoder ke liye. Yeh tools APK mein bundle nahin huay.
- Initial real build failure: missing JDK 17 toolchain. Downloaded JDK ke saath pehli wrapper request managed proxy CA trust ki wajah se fail hui. Environment ki existing trusted CA use hui; TLS verification enabled rahi.
- Implementation ke dauran transient compile failures bhi fix ki gayin, jin mein `PdfDocument.use` ki incompatible Closeable assumption shamil thi. Final build result success hai.
- Runtime app permissions: Internet/LAN access, network/Wi-Fi state aur multicast. AndroidX ka app-specific non-exported receiver permission bhi manifest mein hai. Ads, analytics ya AD_ID permission nahin.

Normal machine par reproduction:

```sh
./gradlew :core:test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
./gradlew :core:generateSamples
python3 scripts/validate-legacy-samples.py
python3 scripts/validate-pwg.py
```

Test emulator par service enable karke:

```sh
adb install -r app/build/outputs/apk/play/debug/app-play-debug.apk
adb install -r app/build/outputs/apk/androidTest/play/debug/app-play-debug-androidTest.apk
adb shell settings put secure enabled_print_services app.uprint.android/app.uprint.android.UPrintService
adb shell am instrument -w -r app.uprint.android.test/androidx.test.runner.AndroidJUnitRunner
```

Yeh secure setting test emulator ke liye hai; user phone par app ka **Enable Android Print Service** shortcut use karein. Existing phone services ki settings overwrite na karein.

## Evidence

`docs/verification/` mein baseline/final build logs, JUnit XML, Android instrumentation output, lint report, signature verification, supplied-stream decoder results aur PS render PNGs shamil hain. Test APK bhi deliverables mein diya gaya hai. Updated source mein machine-local `local.properties`, build caches, SDK/JDK, signing keystore aur generated build directories package nahin kiye gaye.

## Baqi physical checks

HP3390 ka current IP, actual PCL/PS output, margins/origin, page order, repeated copies, native range/orientation/cancel, firmware aur network behavior user ke test se confirm honge. IPP/PWG ke liye advertised capabilities wala real printer abhi test nahin hua. USB, Bluetooth, Wi-Fi Direct aur proprietary vendor languages implement nahin. Tafseel `compatibility-roadmap.md` aur `hp3390-android-test.md` mein hai.
