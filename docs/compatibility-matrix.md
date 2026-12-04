> Historical pre-takeover document. Current verified results: [verification-report.md](verification-report.md); current scope: [compatibility-roadmap.md](compatibility-roadmap.md). Neechay purana record preserve kiya gaya hai.

# Compatibility matrix

Statuses: **Fully tested** = printed on a physical device by us, with date/result recorded. **Protocol-compatible, untested** = the printer is documented to accept the protocol we send, and the stream is validated against a simulator only. **Partial**, **Unsupported**, **Requires vendor driver**.

**Today there are zero "Fully tested" rows.** Everything below is simulator-verified at best.

| Family | Transport | Language we send | Status | Evidence / notes |
|---|---|---|---|---|
| HP LaserJet 3390/3392 | RAW 9100, LPD | PCL5 raster (PJL wrapper); PostScript raster as fallback | Protocol-compatible, untested | HP datasheets list PCL5e/PCL6/PS3 emulation + 10/100 Ethernet. Your config page shows LPD + HP SLP enabled and no IPP. Stream validated by 18 JVM tests against mock printers. **Needs your physical test (see README, step "First real print").** |
| Other HP LaserJet (PCL5e capable) | RAW 9100, LPD | PCL5 raster | Protocol-compatible, untested | Generic profile; per-model margins unverified |
| Any PostScript L2/L3 laser (Brother HL, Ricoh, Kyocera, Lexmark, Xerox, Konica Minolta, OKI, Sharp, Toshiba with PS option) | RAW 9100, LPD | PostScript raster | Protocol-compatible, untested | Standard PS filters only (ASCII85 + RunLength); no model verified |
| Modern driverless (IPP Everywhere / AirPrint / Mopria) | IPP | PWG-Raster / URF / PDF | **Not implemented yet** (Stage 2) | System plugins (Mopria, HP Print Service Plugin) already cover these |
| Canon LBP (CAPT / UFRII) | — | host-based | Requires vendor driver | No lawful open implementation in this project |
| Samsung/Xerox SPL / Dell/Samsung GDI | — | SPL | Requires vendor driver | Open implementation exists (SpliX, GPL) — candidate Stage 6 module |
| HP ZjStream (LJ 1018/1020 etc.) | — | ZjStream | Requires vendor driver | Open implementation exists in HPLIP/foo2zjs (GPL) — candidate Stage 6 |
| Epson ESC/P-R inkjets, Canon BJNP inkjets, HP inkjets (PCL3GUI) | — | vendor raster | Requires vendor driver | Upstream open drivers exist (see licensing.md) |
| ESC/POS receipt printers | RAW 9100 / Bluetooth / USB | ESC/POS | Unsupported (optional module, Stage 5) | |
| Zebra ZPL | RAW 9100 / USB | ZPL | Unsupported (optional module) | |
| USB printers | USB host | PCL/PS raster | Unsupported (Stage 5) | USB filter + transport not written |
| Wi-Fi Direct, Bluetooth | — | — | Unsupported (Stage 5) | |
