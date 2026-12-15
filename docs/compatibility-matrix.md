# Hardware compatibility matrix

**This is a test template: every row below is UNVERIFIED.**

A device may only be marked **VERIFIED** after physical paper output has been confirmed on that exact device, with the date, firmware and driver recorded. An open TCP port, an mDNS announcement or a protocol response is *not* proof that the printer accepts our data or that paper comes out.

## Status values

| Status | Meaning |
|---|---|
| UNVERIFIED | Not tested on real hardware yet (all rows start here). |
| VERIFIED | Physical paper output confirmed: correct pages, order and legibility. |
| PARTIAL | Paper came out but something was wrong (orientation, margins, missing pages, wrong language). |
| FAILED | Tested and no usable output. |
| NOT SUPPORTED | The device needs a vendor-only driver or transport we do not implement. |

## How to record a test

1. Connect the printer (same Wi-Fi/LAN, USB OTG or paired Bluetooth) and add it in PrintScan Pro.
2. Print the built-in 2-page test document, then a real PDF.
3. Check the paper: both pages, correct order, readable text, no garbage characters.
4. Fill the row: model, firmware, driver/language, transport, status, date, tester, evidence (photo or log path).
5. Keep FAILED and PARTIAL rows visible - they are as useful as VERIFIED ones.

## Print & scan matrix

| Brand | Model | Transport | Driver / language | Status | Date | Tester | Evidence / notes |
|---|---|---|---|---|---|---|---|
| HP | (fill model) | IPP (631) | PWG Raster / PS / PCL as advertised | UNVERIFIED | - | - | - |
| HP | (fill model) | RAW 9100 | PCL5 raster (PJL) | UNVERIFIED | - | - | - |
| HP | (fill model) | LPD 515 | PCL5 raster / PostScript | UNVERIFIED | - | - | - |
| HP | (fill model) | eSCL (scan only) | eSCL JPEG/PDF | UNVERIFIED | - | - | - |
| HP | (fill model) | USB-OTG | PCL5 / PostScript | UNVERIFIED | - | - | - |
| HP | (fill model) | Bluetooth SPP | PCL5 / PostScript | UNVERIFIED | - | - | - |
| Canon | (fill model) | IPP (631) | PWG Raster / PS / PCL as advertised | UNVERIFIED | - | - | - |
| Canon | (fill model) | RAW 9100 | PCL5 raster | UNVERIFIED | - | - | - |
| Canon | (fill model) | LPD 515 | PCL5 raster / PostScript | UNVERIFIED | - | - | - |
| Canon | (fill model) | eSCL (scan only) | eSCL JPEG/PDF | UNVERIFIED | - | - | - |
| Canon | (fill model) | USB-OTG | PCL5 / PostScript | UNVERIFIED | - | - | - |
| Canon | (fill model) | Bluetooth SPP | PCL5 / PostScript | UNVERIFIED | - | - | - |
| Epson | (fill model) | IPP (631) | PWG Raster / PS / PCL as advertised | UNVERIFIED | - | - | - |
| Epson | (fill model) | RAW 9100 | PostScript / ESC/P-R | UNVERIFIED | - | - | - |
| Epson | (fill model) | LPD 515 | PostScript | UNVERIFIED | - | - | - |
| Epson | (fill model) | eSCL (scan only) | eSCL JPEG/PDF | UNVERIFIED | - | - | - |
| Epson | (fill model) | USB-OTG | PostScript | UNVERIFIED | - | - | - |
| Epson | (fill model) | Bluetooth SPP | PostScript | UNVERIFIED | - | - | - |
| Brother | (fill model) | IPP (631) | PWG Raster / PS / PCL as advertised | UNVERIFIED | - | - | - |
| Brother | (fill model) | RAW 9100 | PCL5 raster / PostScript | UNVERIFIED | - | - | - |
| Brother | (fill model) | LPD 515 | PCL5 raster / PostScript | UNVERIFIED | - | - | - |
| Brother | (fill model) | eSCL (scan only) | eSCL JPEG/PDF | UNVERIFIED | - | - | - |
| Brother | (fill model) | USB-OTG | PCL5 / PostScript | UNVERIFIED | - | - | - |
| Brother | (fill model) | Bluetooth SPP | PCL5 / PostScript | UNVERIFIED | - | - | - |

## Known driver limitations

- Canon CAPT/UFR II, Epson ESC/P-R, Samsung SPL and HP host-based inkjets (PCL3GUI/ZjStream) need vendor drivers. They only work if the device also exposes IPP Everywhere / Mopria / PostScript / PCL5.
- Bluetooth receipt and label printers (ESC/POS, ZPL) are not supported.
- IPP printing is experimental: PWG monochrome/simplex at 300 dpi is implemented; colour, duplex and URF/PDF-only devices are not certified.
- RAW/LPD success means the bytes were accepted; it does not prove paper output.
