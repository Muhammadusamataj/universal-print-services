> Historical pre-takeover document. Current verified results: [verification-report.md](verification-report.md); current scope: [compatibility-roadmap.md](compatibility-roadmap.md). Neechay purana record preserve kiya gaya hai.

# Test report — SIMULATED ONLY (no physical printer involved)
Run: JUnit 4.13.2 on JDK 21, Kotlin 2.0.21, `core` module. Result: **OK (18 tests)**.

| Test | What it proves | Type |
|---|---|---|
| packBitsRoundTrip, ascii85RoundTrip | encoders are lossless | unit |
| pclStreamIsStructurallyValidAndLossless | 3 A4 pages: PJL wrapper, `ESC&l26A`, copies, per-page `ESC*r#S/#T`, every sampled row decodes to the source bits, tail `ESC E` + UEL; duplex not emitted without support | stream validation |
| postscriptStreamDecodesToOriginal | ASCII85→RunLength decode equals the source raster; `/PageSize [595 842]` | stream validation |
| ditherProducesBlackForDarkAndWhiteForLight | 1 = black convention | unit |
| rawTcpDeliversEveryByte | 3 MB arrives byte-identical through a slow mock 9100 server | mock TCP printer |
| lpdFollowsRfc1179 / lpdNackBecomesProtocolError | queue select, control/data file subcommands, acks, rejection → clear error | mock LPD server |
| closedPortGivesClearError | connection refused → `CONNECTION_REFUSED` with readable message | failure handling |
| cancelAbortsStalledTransferQuickly | cancelling a 60 MB send to a printer that never reads returns in <3 s | cancellation |
| portProbeDistinguishesOpenAndClosed | open vs closed port | network |
| pjlIdentifyParsesModelAndStatus | `INFO ID` / `INFO STATUS` parse; model → `hp-laserjet-3390` profile | mock PJL |
| multiPageJobReachesMockPrinterAsValidPcl | engine end-to-end, 3 pages | integration |
| fallsBackToLpdWhenRawPortClosed | raw refused → LPD succeeds, both attempts reported | integration |
| reportsFailureWhenEverythingIsDown | all transports fail → `success=false`, error + attempts | integration |
| postscriptPathWorksEndToEnd | forced PS language | integration |
| cancelWhileRenderingStopsJobAndLeavesNoSpool | cancel mid-job, no connection opened, spool deleted | integration |

Additional independent check: a separate Python decoder re-parsed `samples/test-2pages-hp3390.pcl` (2 pages, 2384×3412 each) and the decoded image matched the intended page.

Additional independent check (2026-11-11): Ghostscript (Ubuntu package `ghostscript`, a real PostScript interpreter) rendered `samples/test-2pages.ps` without errors into 2 A4 pages showing the frame, ruler and gray ramp. This validates the PostScript syntax only; it says nothing about the printer's own PS emulation. No independent PCL interpreter was available; PCL is validated by our own decoders only.

**Not tested:** Android classes (PrintService, rasteriser, UI), any physical printer, IPP, USB.
