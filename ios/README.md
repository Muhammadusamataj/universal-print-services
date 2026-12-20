# PrintScan Pro - iPhone companion

A SwiftUI companion for the Android app. It focuses on what makes sense on iOS:
scanning, viewing/annotating PDFs, AirPrint, and reading the same **end-to-end
encrypted sync folder** the Android app writes.

- **Direct printing** (RAW 9100 / LPD / IPP / USB / Bluetooth) is Android-only and
  stays in the Android app; iOS prints through **AirPrint**.
- The sync format is shared: PBKDF2-HMAC-SHA256 (310,000) -> AES-GCM key unwrap ->
  AES-GCM payload (`PSV1` + IV + ciphertext, original name inside).

## Status

Scaffold only: it needs a Mac with Xcode to build (`open ios/PrintScanPro.xcodeproj`
- create the project from these sources with the iOS App template, SwiftUI lifecycle).
No Swift toolchain is available on the development machine this was written on, so it
is not compiled or tested yet.

## Files

- `PrintScanPro/PrintScanProApp.swift` - app entry, tab shell and views
- `PrintScanPro/DocumentStore.swift` - document model, PDF storage and the VisionKit scanner
- `PrintScanPro/SyncCrypto.swift` - decrypts the Android sync folder on iOS
- `PrintScanPro/SyncStore.swift` - reads/unlocks the sync folder and lists decrypted scans
- `PrintScanPro/SyncView.swift` - sync folder picker, passphrase/recovery key, document list
