# Architecture

```
 In-app UI (Compose)  ─┐                       ┌─ RawTcpTransport (9100)
                       ├─> PrintRunner ─> PrintEngine ─┤
 UPrintService (system)┘        │                └─ LpdTransport (515, RFC 1179)
                                ▼
            PageSource (lazy, 1 page in RAM)  ──>  PclRasterEncoder | PsRasterEncoder  ──> spool file
   PdfRasterSource / ImageRasterSource / TextPdf   (band rendering, 256 rows)
 Discovery (NSD, optional)   PortProbe + PjlProbe  ->  DriverProfiles.match(model)
```
- `core` is pure Kotlin/JVM (no Android classes) so every protocol path is testable on a laptop.
- Memory: A4 @ 300 dpi page = 1.1 MB packed; Android bitmap is only 256 rows at a time (~2.5 MB).
- A job "succeeds" when the printer accepted all bytes. Paper output cannot be confirmed over raw/LPD.
- Known limits: PCL output is a 1-bit raster (no vector text → large files, 300 dpi); copies use `ESC&l#X` (uncollated); LPD cannot use privileged source ports; no preview, page-range, scale or n-up UI yet; DOCX not supported.
