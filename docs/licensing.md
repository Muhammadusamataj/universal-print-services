# Licensing notes (verify before shipping — this is not legal advice)

- Code in this repository is original. Nothing from NokoPrint was copied.
- Encoders follow public specs: HP PCL 5 Technical Reference, HP PJL Technical Reference, Adobe PostScript Language Reference (3rd ed.), TIFF 6.0 PackBits, RFC 1179 (LPD).
- Candidate upstream components for later stages and their usual licences (check the exact version you pull): CUPS filters (Apache-2.0 with exceptions), HPLIP (mixed GPL/BSD/MIT), SpliX (GPL-2), Gutenprint (GPL-2+), Epson ESC/P-R driver (GPL/LGPL), Ghostscript (AGPL-3 or commercial), MuPDF (AGPL-3 or commercial), PDFium (BSD-3). **GPL/AGPL components linked into an APK oblige you to offer the corresponding source and use compatible licensing for the combined work**; process-separated or optional downloadable modules need a separate review.
- Android's `PdfRenderer` (used now) is part of the platform; no extra licence.
