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
- App shell (`app`): Compose Navigation with four tabs (Scan / Files / Print / Settings), screen-level ViewModels and a branded Material 3 theme (English/Urdu, RTL).
- Document manager: saved scans in `filesDir/scans`, with virtual folders/tags in `.meta`, OCR text in `.ocr`, and page tools in `PdfTools` (reorder, delete, append, merge, export PDF/JPG/ZIP).
- Print reliability: `PrintJobJournal` (DataStore) records a job as RUNNING before any bytes are sent and updates it afterwards; a RUNNING entry after a restart is shown as UNKNOWN instead of being retried silently. `PrinterQueues` serializes submissions per printer.
- Annotations: reusable signature PNGs live in `filesDir/signatures`; signatures, pen/highlighter strokes and text boxes are flattened by `PdfTools.annotatePage` (render page at 200 dpi, draw, rewrite the PDF).
- Known limits: PCL output is a 1-bit raster (no vector text → large files, 300 dpi); copies use `ESC&l#X` (uncollated); LPD cannot use privileged source ports; DOCX is not supported (print it through its own app's Print menu).
