# UniversalPrint — takeover technical audit (2026-11-11)

Yeh audit attached `UniversalPrint-project.zip` ke maujooda source par hua hai. Project dobara se nahin banaya gaya. Original ZIP aur supplied sample files ko preserve kiya gaya hai. `docs/previous/README-pre-takeover.md` mein purana README bhi maujood hai.

## Asal project ke daawon ki independent tasdeeq

- Asal source ko `/workspace/baseline/UniversalPrint` mein alag extract karke build kiya: **18 JVM tests pass**, aur Android APK **successfully compile** hua. Source mein Android compile failure reproduce nahin hua; missing wrapper, JDK 17 aur SDK build setup ki rukawat the.
- Pehli build JDK 17 na hone ki wajah se fail hui; downloaded JDK ko environment proxy ki CA trust dene ke baad dependencies resolve huin. TLS verification band nahin ki gayi.
- HTML preview static documentation hai; yeh Android UI ya PrintService ka executable test nahin hai.
- Historical NokoPrint inspection aur toner/config-page ke daawon ko verify karne ke liye required APK/config page is attachment mein nahin the. Un documents ko historical evidence samjhein. Is takeover mein NokoPrint code/assets/driver data use nahin huay.

## File/module review aur durustiyan

| Hissa | Audit finding | Amal / baqi hadd |
|---|---|---|
| Root Gradle/settings | AGP 8.7.3, Kotlin 2.0.21, Compose compiler plugin compatible; wrapper missing | Official Gradle 8.9 wrapper aur distribution SHA-256 pin add; JDK 17 aur API 35 build execute |
| `app/build.gradle.kts` | Unused lifecycle-viewmodel-compose dependency | Remove ki; Android instrumentation test dependencies sirf `androidTest` mein; version 0.2.0 |
| Manifest / service XML | Real PrintService action, exported service aur BIND_PRINT_SERVICE permission durust the | Retain; Android 12+ backup/transfer exclusion rules add; ads/analytics/AD_ID permissions nahin |
| `Model` | Negative/overflow page dimensions, silently clamped copies; cancellation hooks repeat ho sakte the | Dimensions/copies validate; cancellation idempotent; delivery-state model add |
| `PrintEngine` | Har transport par do attempts; data bhejne ke baad bhi resend/fallback | Same-transport retry hata di. Sirf proven NOT_SENT failure par agla transport; uncertain outcome par stop aur clear message |
| RAW TCP | Partial write state unknown; cancellation drain ke dauran swallow hoti thi; stalled write ki timeout nahin | Write se **pehle** uncertain flag; drain cancellation propagate; whole transfer deadline; hook/deadline cleanup |
| LPD | Lost final ACK par duplicate risk; queue/user newline injection; locale-dependent file number | ACK-loss uncertain; queue/user validate; ASCII digits/positive job ID; deadline aur cancellation cleanup |
| PCL5 encoder | Maujooda raster/PJL/PackBits implementation functional mock tests se pass | Preserve; cancellable page rendering aur final cancellation check add. Printer coordinate origin, margins aur emulation physical test pending |
| PostScript encoder | Maujooda ASCII85/RunLength output valid; full-page compression cancellation latency | Row-wise compression/cancellation; generated output Ghostscript se independently render |
| PackBits / ASCII85 / Dither | Existing round trips pass | Preserve. Reference decoders trusted internally generated data ke liye hain; public/untrusted parser banane se pehle mazeed strict validation chahiye |
| Driver profiles / registry | Unknown model ko automatic PCL5 milta tha; brand language ka saboot nahin | Naya modular RasterDriver registry; safe detect() returns no profile on unknown evidence. UI explicit manual selection mangti hai. Legacy `match()` purane callers ke liye retained hai, current UI isay use nahin karti |
| IPP | Asal project mein implementation nahin | Bounded codec, Get-Printer-Attributes, Print-Job, HTTP/IPPS, no redirects, fixed-length streaming; advertised format checks. PWG ke liye sgray_8/300dpi lazmi. Authentication UI, full collections, job-state polling aur remote Cancel-Job abhi baqi |
| PWG | Asal project mein implementation nahin | Standard 1796-byte network-order header aur row RLE; monochrome sgray_8 derived from 1-bit source; simplex. Independent libcups decode/pixel comparison pass. Color/grayscale fidelity, duplex sheet-back transforms aur certification baqi |
| Android rasterizers | Band design achha; full image allocation bari ho sakti thi; begin() failure resource leak; no render cancellation | Per-band token checks, fit inside safe margins, bounded image decode, bitmap/PFD cleanup. Android native rendering ke results test report mein alag hain |
| PrintRunner | Cache files exceptions par leak; input/text unbounded | 100MB input, 1MB plain-text, cancellation-aware copy/cleanup. Engine 500 pages aur 256MB spool limit enforce karta hai |
| PrinterStore | Read-modify-write separate tha; concurrent edits kho sakte the | Atomic DataStore edits; IPP URI aur explicit language persist. Corrupt/incompatible stored JSON recovery UI abhi baqi; invalid data par auto-delete migration nahin |
| UPrintService | Discovery only initial snapshot; stop/destroy ignored; no state tracking; framework IDs IO thread par; temp/PFD lifecycle problems | Main-thread framework calls; live saved-printer flow/removal; discovery/tracking scope cancellation; port validation; requested media dimensions; native PDF par extra shrink remove; invalid copy count ko silently clamp karne ki bajaye reject; range mapping; statuses/progress; disconnect/destroy tokens close karte hain |
| In-app UI | No Android-only diagnostic document, no print-settings entry; fixed protocol ports/queue | Built-in two-page PDF test, enable-service shortcut, configurable IP/ports/queue/IPP URI/driver/language; safe cancellation and screen-disposal cleanup |
| NSD Discovery | Best-effort mDNS scan; legacy resolve API concurrent requests drop kar sakti hai; TXT path/capability evidence insufficient | Discovery print compatibility ka saboot nahin. Manual config reliable entry point hai. Serialized resolution, TXT `rp`/`pdl` ingestion, resolved-port propagation aur lifecycle refresh roadmap mein hain |

## Security aur reliability boundaries

- Production app local DataStore/cache, Android renderer, aur user ke configured printer connections use karti hai. Advertisement, analytics SDK, tracking endpoint ya runtime driver downloads add nahin kiye gaye.
- RAW/LPD aur plain IPP LAN par unencrypted hain; IPPS platform TLS verification use karta hai. Self-signed certificates ko silently trust nahin kiya jata.
- RAW success ka matlab local TCP submission hai; printer acceptance ya paper output ka proof nahin. LPD final ACK aur IPP successful response bhi physical output ki guarantee nahin.
- Failure/cancellation ke baad printer tak pohanchay huay pages wapas nahin liye ja sakte. Uncertain result par automatic resend rokna deliberate hai. User ko tray/queue check karke hi manual retry karna chahiye.
- PDF/image/text parsing Android platform ki security updates par depend karti hai. Input/page/spool/image caps resource exhaustion ka risk kam karte hain; har PDF ki rendering time bound nahin hoti.
- Submission state abhi process memory mein hai; process-persistent job journal/crash recovery implement nahin. Process death/OEM spooler requeue behavior ko separate test chahiye. In-process uncertain retry protection ko restart-safe delivery guarantee na samjhein.
- Concurrent independent jobs ke liye centralized per-printer scheduling/busy reporting abhi baqi hai. RAW/LPD remote queue/paper/toner status implement nahin.
- PCL/PS model profiles generic capability estimates hain. HP3390 duplex ko bina physical validation ke advertise nahin kiya gaya. Unknown printer ko brand name se working nahin maana jata.

## Official references

- Android PrintService: https://developer.android.com/reference/android/printservice/PrintService
- PrinterDiscoverySession: https://developer.android.com/reference/android/printservice/PrinterDiscoverySession
- PrintDocument: https://developer.android.com/reference/android/printservice/PrintDocument
- IPP encoding/transport: https://www.rfc-editor.org/rfc/rfc8010
- IPP operations: https://www.rfc-editor.org/rfc/rfc8011
- LPD: https://www.rfc-editor.org/rfc/rfc1179
- PWG Raster 5102.4: https://ftp.pwg.org/pub/pwg/candidates/cs-ippraster10-20120420-5102.4.pdf

PWG/IPP code public specifications se original implementation hai. CUPS library sirf host-side independent verification ke liye use hui; APK mein CUPS/Ghostscript ya koi vendor driver bundle nahin hua.
