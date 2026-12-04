# Compatibility roadmap

**Abhi kisi physical printer ko FULLY_TESTED nahin mark kiya gaya.** Brand logo ya TCP port open hona supported print language ka saboot nahin hai.

| Target | Maujooda implementation | Verification ki hadd |
|---|---|---|
| HP LaserJet 3390/3392 | Configurable RAW/LPD; PCL5e raster + PJL; manually selected PS | Mock/stream tests; physical pages pending |
| HP/Canon/Epson/Brother/Samsung/Xerox/Ricoh/Kyocera aur doosray models with genuine PostScript L2/3 | Generic PS via RAW, LPD, ya advertised IPP | Protocol path tested; model-specific hardware unverified |
| Genuine PCL5 raster printers | Generic PCL5 via RAW/LPD; IPP par advertised PCL format required | PCL6-only/PCL XL ko PCL5 nahin samjha jata; model verification required |
| PWG-capable modern IPP printers | Experimental IPP + PWG sgray_8 at 300x300dpi; monochrome/simplex | Mock IPP + libcups decode tested; IPP Everywhere/Mopria/AirPrint certification nahin |
| URF-only / PDF-only IPP printers | Unsupported language, safe refusal | Native PDF passthrough/URF pending |
| Canon CAPT/UFRII, Epson ESC/P-R, Samsung SPL, HP ZjStream/PCL3GUI | Vendor-specific drivers absent | Brand support ka blanket dawa nahin |
| USB, Wi-Fi Direct, Bluetooth | Abhi transports nahin | Separate Android permission/device lifecycle work required |

## Agli priorities

1. HP3390 par built-in two-page test; PCL physical origin, margins, page order, copies aur PS language selection validate. IP address configurable rakhein. Result/firmware/date record hone par hi profile status badlein.
2. Native PrintService on real Android 8–15 devices: service enable/reconnect, job cancellation, printer removal, page ranges/orientation/copies; OEM-specific spooler checks. Same-printer queue serialization, persistent submission journal aur process-death/OEM requeue recovery improve.
3. IPP device tests: real advertised media/resolution/imageable-area model persist; Validate-Job/fidelity, printer/job reasons, Get-Job-Attributes/Cancel-Job, authentication, IPPS trust UX. Full IPP Everywhere conformance suite chalayein.
4. PWG: negotiated dpi/media aur 8-bit true grayscale/color source, back-side transforms, duplex, unsupported-attribute handling. Current sgray_8 output monochrome dithered source hai.
5. Discovery: serialized legacy NSD resolution, TXT rp/pdl/UUID, actual endpoint port/path, duplicate merge, removal/TTL aur foreground lifecycle.
6. File UX: preview, explicit in-app page ranges/scaling modes, EXIF image orientation, collated copies, edit existing printer config, corrupt-data recovery with reviewable export.
7. Vendor modules: sirf documented/open-source drivers; licence/source-distribution review ke baad. PCL XL, ESC/P-R, SPL, ZjStream ko alag modules aur real fixture/device tests dein. NokoPrint proprietary material copy na karein.
8. USB host first, phir Wi-Fi Direct aur feasible Bluetooth printer protocols. Bluetooth connectivity se arbitrary A4 printer compatibility assume na karein.
