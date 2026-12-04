# Universal Print (working title)

Ad-free, offline-first Android printing app + Android PrintService. **Status: Stage 1 core engine done and simulator-tested; Android layer written but NOT yet compiled; nothing verified on a physical printer yet.**

## What works (verified)
`core/` (pure Kotlin): PCL5 raster encoder (+PJL), PostScript raster encoder, RAW 9100 and LPD (RFC 1179) transports, PJL model/status probe, port probe, print engine with transport fallback + retry + cancellation, driver profiles. **18 JUnit tests pass** against mock printers (simulated — see `docs/test-report.md`).

## What is written but unverified
`app/`: Compose UI, add-by-IP with diagnostics, mDNS discovery, band-wise PDF/image/text rasteriser, `UPrintService` (system Print menu). Needs a build in Android Studio; expect small compile fixes.

## Not implemented yet
IPP / IPP Everywhere, PWG-Raster/URF, PCL XL, vendor drivers (SPL, CAPT, ZjStream, ESC/P-R), USB, Wi-Fi Direct, Bluetooth, DOCX, print preview, page ranges, scale/n-up, SNMP identification. See `docs/compatibility-matrix.md`.

## First real print on the HP LaserJet 3390 (no Android build needed)
Pre-generated jobs are in `samples/`. From a PC on the same network:
- Linux/macOS: `cat samples/test-2pages-hp3390.pcl | nc 192.168.10.24 9100`
- Windows PowerShell: `$b=[IO.File]::ReadAllBytes('test-2pages-hp3390.pcl');$c=New-Object Net.Sockets.TcpClient('192.168.10.24',9100);$s=$c.GetStream();$s.Write($b,0,$b.Length);$s.Close();$c.Close()`
- If `.pcl` fails, try `samples/test-2pages.ps` (PostScript path).
Expect 2 pages: frame 4 mm from the edges, ruler (check 100% scale), gray ramp. Note your status page showed **black cartridge 1% / "Order black cartridge"**: faint or missing output may be toner, not software. Also DHCP is on: reserve 192.168.10.24 in the router so the IP does not change.

## Build
Android Studio Ladybug+ / JDK 17. Open the folder (Gradle wrapper is not included; Studio creates it, or run `gradle wrapper`).
- Core tests: `./gradlew :core:test`
- APK: `./gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/`
Then: Settings → Connected devices → Printing → enable "Universal Print".

## Docs
`docs/nokoprint-interop-findings.md`, `architecture.md`, `compatibility-matrix.md`, `adding-a-printer-model.md`, `licensing.md`, `test-report.md`.
