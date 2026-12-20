# Play Store screenshot plan - PrintScan Pro

Play needs **2-8 phone screenshots per language**: PNG/JPEG, 16:9 se 9:16, har side 320-3840 px.
Frame them at **1080x1920** and keep the same order for English and Urdu. The first two decide most installs.

## Recommended set (8) - English + Urdu

| # | Screen | What must be visible | Caption (EN) | Caption (UR) |
|---|---|---|---|---|
| 1 | Scan Home | Search pill, 4 quick tiles (Scan highlighted), printer strip with green dot + Ready, Recent row with OCR pill | Scan, organize, print | اسکین، ترتیب، پرنٹ |
| 2 | Document Detail | Page preview, filmstrip, "Page 1 of N", action row | Every page under control | ہر صفحہ آپ کے کنٹرول میں |
| 3 | OCR + Document info | Extracted text, English/Urdu chips, detected details (date, amount, email) | Text from any scan, EN & UR | کسی بھی اسکین سے متن |
| 4 | Sign & annotate | Placed signature, one pen stroke, one redaction box, X/Y/Size sliders | Sign, mark up, redact | سائن، نشان زد، ریڈیکٹ |
| 5 | Print preview | Dithered preview, filmstrip, sticky bar `[Printer · A4 · 1 copy] Print` | Print anywhere on your network | اپنے نیٹ ورک پر کہیں بھی پرنٹ |
| 6 | Print settings / job sheet | Bottom sheet with quality, duplex, scale - or live job progress + Retry | Exactly what will print | بالکل وہی جو پرنٹ ہوگا |
| 7 | Files manager | Search bar, folder/tag chips, grid/list toggle, multi-select bar | A real document manager | مکمل ڈاکومنٹ مینیجر |
| 8 | Privacy + theme | AMOLED dark and light mode, "No ads · No watermark · On-device OCR" | Private · No ads · No watermark | نجی · بغیر اشتہار · بغیر واٹر مارک |

## Extra shots (website, README, feature graphic - not all in Play)
- ID card copy: front/back, 4 layouts, AI 4x
- Vault: credential lock + encrypted document list
- E2EE sync + the browser viewer
- Urdu RTL home
- Tools tab (merge / compress) once it ships
- Print history / diagnostics report

## Do / Don't
- Caption ek line, top par, har shot mein same font/position.
- Sirf asal UI dikhayein - na "PDF to Word" jaisi features jo hain hi nahi, na cloud jab tak enable na ho.
- Printer brand ka logo/naam bina disclaimer ke na dikhayein.
- Pehla frame saaf rakhein: notification clutter, fake ratings stars na ho.
- Dark AMOLED shots scanner app ke liye strong hain; variety ke liye ek light-mode shot rakhein.
- Har redesign ke baad refresh karein: `play-store/screenshots-1.9/` Home redesign se pehle ka hai.

## Assets already in the repo
- `play-store/icon-512.png`, `play-store/feature-graphic-1024x500.png`
- Short/full description + release notes: `play-store/store-listing.md`
- Old screenshots: `play-store/screenshots/` (pre-1.7) and `play-store/screenshots-1.9/` (pre-latest Home redesign)
