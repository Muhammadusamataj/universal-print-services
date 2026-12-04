# Source change inventory

Original ZIP SHA-256: `4b1b6f4f7ea8c9ca50d1b730d4abcd42cc4f61d611108e731ce08a4469d1b21c`

No original files were removed. Changes are justified in technical-audit.md; supplied sample binaries remain unchanged.

## Modified original files

- README.md
- app/build.gradle.kts
- app/src/main/AndroidManifest.xml
- app/src/main/kotlin/app/uprint/android/AddPrinterScreen.kt
- app/src/main/kotlin/app/uprint/android/MainActivity.kt
- app/src/main/kotlin/app/uprint/android/PrintRunner.kt
- app/src/main/kotlin/app/uprint/android/PrinterStore.kt
- app/src/main/kotlin/app/uprint/android/Rasterizers.kt
- app/src/main/kotlin/app/uprint/android/UPrintService.kt
- core/build.gradle.kts
- core/src/main/kotlin/app/uprint/core/DriverProfile.kt
- core/src/main/kotlin/app/uprint/core/Model.kt
- core/src/main/kotlin/app/uprint/core/PclRasterEncoder.kt
- core/src/main/kotlin/app/uprint/core/PrintEngine.kt
- core/src/main/kotlin/app/uprint/core/Probes.kt
- core/src/main/kotlin/app/uprint/core/PsRasterEncoder.kt
- core/src/main/kotlin/app/uprint/core/Transports.kt
- core/src/test/kotlin/app/uprint/core/tools/TestPageMain.kt
- docs/compatibility-matrix.md
- docs/test-report.md

## Added files

- .gitignore
- app/src/androidTest/kotlin/app/uprint/android/PrintingInstrumentedTest.kt
- app/src/main/kotlin/app/uprint/android/AndroidTestPage.kt
- app/src/main/res/drawable/ic_printer.xml
- app/src/main/res/xml/data_extraction_rules.xml
- core/src/main/kotlin/app/uprint/core/DriverRegistry.kt
- core/src/main/kotlin/app/uprint/core/Ipp.kt
- core/src/main/kotlin/app/uprint/core/PageSelection.kt
- core/src/main/kotlin/app/uprint/core/PwgRasterEncoder.kt
- core/src/test/kotlin/app/uprint/core/IppTest.kt
- core/src/test/kotlin/app/uprint/core/PageOptionsTest.kt
- core/src/test/kotlin/app/uprint/core/PwgTest.kt
- core/src/test/kotlin/app/uprint/core/SafetyTest.kt
- docs/compatibility-roadmap.md
- docs/hp3390-android-test.md
- docs/previous/README-pre-takeover.md
- docs/technical-audit.md
- docs/verification/android-initial-attempt.log
- docs/verification/android-instrumentation.log
- docs/verification/apk-badging.txt
- docs/verification/apk-permissions.txt
- docs/verification/apk-signature.txt
- docs/verification/baseline-build.log
- docs/verification/bootstrap-failure.log
- docs/verification/core-junit/TEST-app.uprint.core.EncodersTest.xml
- docs/verification/core-junit/TEST-app.uprint.core.EngineTest.xml
- docs/verification/core-junit/TEST-app.uprint.core.IppTest.xml
- docs/verification/core-junit/TEST-app.uprint.core.PageOptionsTest.xml
- docs/verification/core-junit/TEST-app.uprint.core.PwgTest.xml
- docs/verification/core-junit/TEST-app.uprint.core.SafetyTest.xml
- docs/verification/core-junit/TEST-app.uprint.core.TransportTest.xml
- docs/verification/core-test-build.log
- docs/verification/final-build.log
- docs/verification/ghostscript.log
- docs/verification/libcups-pwg-validation.log
- docs/verification/lint-results-debug.html
- docs/verification/lint-results-debug.xml
- docs/verification/native-scale-build.log
- docs/verification/original-build.log
- docs/verification/proxy-ca-failure.log
- docs/verification/rendered-ps/page-1.png
- docs/verification/rendered-ps/page-2.png
- docs/verification/supplied-ghostscript.log
- docs/verification/supplied-sample-validation.log
- docs/verification-report.md
- gradle/wrapper/gradle-wrapper.jar
- gradle/wrapper/gradle-wrapper.properties
- gradlew
- gradlew.bat
- scripts/validate-legacy-samples.py
- scripts/validate-pwg.py
