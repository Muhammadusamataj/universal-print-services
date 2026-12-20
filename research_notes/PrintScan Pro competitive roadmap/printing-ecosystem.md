# Android printing ecosystem and PrintScan Pro competitive roadmap

Research notes compiled December 2026 for the report writer. Scope: Android printing (HP, Canon, Epson, Brother, Mopria, AirPrint, Android framework), driverless-printing standards and PDLs, user complaints, physical compatibility testing, scanning protocols, and legal/safety limits. PrintScan Pro context: Android document scanner + direct printer (RAW 9100, LPD 515, IPP/IPPS, eSCL scanning, USB-OTG, Bluetooth) with its own PCL5-raster/PostScript engine, print preview, page ranges, duplex/colour/scale/n-up settings, per-printer queue serialization, crash-safe journal, and an Android PrintService. Physical printer compatibility is not yet verified on real hardware.

## What do the leading printing apps and services offer in 2026?

### Takeaway
Mobile printing in 2026 is layered: Android's built-in Default Print Service (Mopria core) and the optional Mopria Print Service app handle generic Wi-Fi/IPP printing; vendor apps (HP, Canon, Epson, Brother) add guided setup, scanning, supplies and cloud behind accounts; AirPrint is Apple's equivalent. None of the mainstream Android services support USB-OTG or Bluetooth printing, which is PrintScan Pro's structural differentiator.

### Cited Findings

**Android platform layer**
- Android's Default Print Service is built into Android and uses Mopria core print technology; it needs no setup and by default discovers Mopria-certified printers. [Source](https://mopria.org/faq)
- The full Mopria Print Service app adds n-up, media type, tray selection, stapling/finishing, printer authentication, PIN printing, accounting, borderless and print-quality selection, printer info/status, Android for Work, and share-to-print for Office, TIFF, text files and web pages; the Default Print Service covers the basics (colour, copies, duplex, orientation, page range, media size). [Source](https://mopria.org/faq)
- Mopria Print Service supports Wi-Fi and Wi-Fi Direct only - not USB/USB-OTG, Bluetooth, public Wi-Fi hotspots or cellular data. [Source](https://mopria.org/faq)
- Mopria Print Service's 10 November 2026 update targets Android 17 and adds Adaptive UI updates. [Source](https://play.google.com/store/apps/details?hl=en_US&id=org.mopria.printplugin)
- Mopria says its print technology is featured on more than 5 billion Android devices. [Source](https://mopria.org/print-from-android/)
- Android's `PrintService` framework API is a plug-in model for printer discovery and jobs; `PrinterCapabilitiesInfo` exposes only media sizes, resolutions, colour modes, duplex modes and minimum margins to the platform dialog. [Source](https://developer.android.com/reference/android/printservice/PrintService) [Source](https://developer.android.com/reference/android/print/PrinterCapabilitiesInfo)
- Printers are not persisted across discovery sessions; a print service must re-add them each session. [Source](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/printservice/PrinterDiscoverySession.java)
- A May 2026 developer report: a custom PrintService's Bluetooth/USB receipt printer only appears after the user opens the three-dot menu → "All printers" every time, on Android 12-15, with no API to persist a default printer. [Source](https://stackoverflow.com/questions/79936409/android-printservice-printer-not-shown-in-main-list-without-wifi-any-workaroun)

**Vendor apps**
- HP Smart has been renamed/replaced by the "HP" app: guided setup, print, scan, ink levels, device management and support; full functionality requires an HP account and some features may be chargeable. [Source](https://www.itechguides.com/top-5-best-printer-apps-for-android-2026-choose-by-brand-and-model/) [Source](https://www.dialedreviews.com/en/technology/printing-from-a-phone-airprint-mopria-apps-you-can-skip)
- HP app Google Play (US, 2026): 100M+ downloads, 4.1 stars, updated 23 June 2026. [Source](https://www.itechguides.com/top-5-best-printer-apps-for-android-2026-choose-by-brand-and-model/)
- Canon PRINT does setup, print, scan, consumable checks and cloud printing across PIXMA, MAXIFY, SELPHY, imageCLASS, imageRUNNER and imagePROGRAF families; functions vary by printer, country and region, and the US App Store listing requires iOS 17+. [Source](https://www.itechguides.com/best-printing-apps-for-iphone-airprint-hp-epson-canon-brother/) [Source](https://censuus.com/best/printer-apps)
- Epson Smart Panel is Epson's setup/management app for supported models (Wi-Fi setup, action tiles, supplies, support); Epson says it will not find products outside its supported list and directs users to Epson iPrint (printers) or Document Scan (scanners) instead. [Source](https://www.itechguides.com/best-printing-apps-for-iphone-airprint-hp-epson-canon-brother/)
- Epson iPrint supports photos, PDFs, Word/Excel/PowerPoint, email attachments, camera capture, printer status/ink levels, paper and duplex settings, and Epson Connect remote printing. [Source](https://www.itechguides.com/best-printing-apps-for-iphone-airprint-hp-epson-canon-brother/)
- Brother Mobile Connect does guided setup, print/scan/copy, a printer dashboard, supplies monitoring for up to five devices, Refresh EZ Print management and an AI Print Assistant; Brother directs unsupported models to iPrint&Scan. [Source](https://chrome-stats.com/d/com.brother.mfc.mobileconnect) [Source](https://www.itechguides.com/best-printing-apps-for-iphone-airprint-hp-epson-canon-brother/)
- Brother Mobile Connect has ~10.4M downloads, a 4.55 rating and version 2.0.1 dated 6 November 2026 (as of 3 December 2026). [Source](https://chrome-stats.com/d/com.brother.mfc.mobileconnect)
- Canon Print Service (the Android print plug-in) supports colour/B&W, duplex, 2-on-1, borderless, stapling, paper type, secure printing, Department ID, PDF direct printing and discovery by IP address; it is rated 3.2 stars. [Source](https://play.google.com/store/apps/details?hl=en_IN&id=jp.co.canon.android.printservice.plugin)

**AirPrint**
- AirPrint is Apple's driverless print technology for iPhone/iPad/Mac/Vision Pro, with easy discovery, automatic media selection and enterprise finishing options; Apple maintains a searchable list, noting USB-only printers support driverless printing or scanning only from a Mac over USB. [Source](https://support.apple.com/en-us/102895)
- AirPrint uses Bonjour/mDNS discovery, IPP 2.0 and PDF/JPEG/URF; only URF is required of all AirPrint devices, and Apple's clients browse only the subset of IPP printers that advertise URF support. [Source](https://support.apple.com/guide/deployment/airprint-payload-settings-dep3b4cf515/web) [Source](https://www.xerox.co.uk/office/latest/XOGWP-18E.PDF)
- The AirPrint dialog exposes a limited option set: copies, page ranges, colour/B&W, duplex and paper size (community documentation). [Source](https://apple.stackexchange.com/tags/airprint/info)
- New AirPrint printers and servers were required to support TLS 1.2 end-to-end encryption (2016 WWDC - older source). [Source](https://developer.apple.com/videos/play/wwdc2016/725/)
- Printer manufacturers and print-server developers license AirPrint from Apple via airprint@apple.com (2016 WWDC). [Source](https://developer.apple.com/videos/play/wwdc2016/725/)

**Cloud and supplies models**
- HP Instant Ink, Epson ReadyPrint and Brother Refresh EZ Print tie supplies to subscriptions managed in the vendor apps. [Source](https://www.dialedreviews.com/en/technology/printing-from-a-phone-airprint-mopria-apps-you-can-skip)
- Cloud services: Canon Cloud Printing Center needs a Canon account; Epson Connect covers Email Print, Remote Print and Scan to Cloud; Brother Connect Advance offers remote print/copy/scan. [Source](https://www.dialedreviews.com/en/technology/printing-from-a-phone-airprint-mopria-apps-you-can-skip)

### Inferences
- The generic Android path is good enough for ordinary home printing, so a new app wins on the edges: transports it lacks (USB/Bluetooth), better status, better scanning, no account, queue reliability.
- Vendor apps are converging on "account + subscription + cloud"; an offline-first, account-free app is clear counter-positioning.
- Because the Android capability model is narrow (no n-up/tray/finishing), a print service that wants those must implement them in its own in-app UI or encode them in the PDL/IPP job attributes rather than relying on the system dialog.
- Discovery persistence is a platform weakness; our own app UI (not only the system dialog) should own saved printers.

### Gaps
- No reliable 2026 market-share data for Android print apps was found.
- Vendor feature lists come from store listings and secondary roundups, not hands-on testing; they vary by model, region and app version.
- Google Play minimum Android versions for vendor apps were not available in the sources checked, so Android version floors are unverified.

## What is required for driverless printing, and which formats do modern printers accept?

### Takeaway
The four "driverless" profiles all use DNS-SD discovery plus IPP but differ in required PDL: IPP Everywhere mandates PWG Raster (+JPEG for colour, PDF recommended), AirPrint mandates URF, Mopria and Wi-Fi Direct Print Services use PCLm/PWG Raster/PDF. Almost every current network printer speaks IPP with at least PDF or PWG Raster; legacy PCL/PostScript passthrough remains common on office machines; host-based GDI printers are the main unsupported class. The only authoritative per-printer answer is its `document-format-supported` attribute.

### Cited Findings
- IPP Everywhere v1.1 (PWG 5100.14-2020): printers and clients MUST support IPP/2.0 and DNS-SD; printers MUST support PWG Raster; colour printers MUST and mono printers SHOULD support JPEG; printers SHOULD support PDF. [Source](https://ftp.pwg.org/pub/pwg/candidates/cs-ippeve11-20200515-5100.14.pdf)
- PWG: "98% of all printers sold today support IPP/2.0 and DNS-SD"; required formats are PWG Raster and JPEG JFIF (JPEG only required for colour printers); PDF and IPP-USB are recommended. [Source](https://www.pwg.org/ipp/everywhere.html)
- IPP Everywhere clients should prefer PDF when they can produce it, but should retry as raster if the printer rejects the PDF as unprintable (CUPS maintainer advice). [Source](https://pwg.org/archives/ipp/2019/019953.html)
- CUPS wiki: PDF is mandatory for IPP/2.1 and 2.2 printers and optional for IPP/2.0; PWG Raster and JPEG are mandatory. [Source](https://github.com/apple/cups/wiki/IPP-%28Everywhere%29-Mini-Tutorial)
- OpenPrinting: the four driverless standards differ only in PDL selection - AirPrint (URF/Apple Raster, JPEG, PDF), IPP Everywhere (PWG Raster, JPEG, PDF), Mopria (PCLm, PWG Raster, PDF), Wi-Fi Direct Print Services (PCLm, PWG Raster, PDF). [Source](https://openprinting.github.io/driverless)
- Mopria Print Service requires a Mopria-certified printer. [Source](https://mopria.org/faq)
- Red Hat/CUPS: a printer supports driverless printing if it advertises AirPrint, IPP Everywhere, Mopria or Wi-Fi Direct; verify with `ipptool` `get-printer-attributes`, IPP version ≥ 2.0, and a format among `application/pdf`, `image/urf`, `image/pwg-raster` (plus `image/jpeg` for colour). [Source](https://docs.redhat.com/en/documentation/red_hat_enterprise_linux/9/html/configuring_and_using_a_cups_printing_server/determining-whether-a-printer-supports-driverless-printing_configuring-printing)
- IPP printers report formats in `document-format-supported`; many also accept legacy PostScript and PCL, and `application/octet-stream` asks the printer to auto-detect with widely varying accuracy (PWG IPP guide). [Source](https://pwg.org/ipp/ippguide.html)
- AppSocket/RAW (port 9100) has no standards document and no security; LPD (515, RFC 1179) is not recommended when other protocols are available and spools the whole job before sending; IPP (631) adds status, authentication and encryption (CUPS docs). [Source](https://openprinting.github.io/cups/doc/network.html) [Source](https://www.brooksnet.com/tcpip-printing-overview/)
- HP Jetdirect: 9100 raw printing, 515 LPD, 631 IPP; ports 9101/9102 are parallel ports 2/3 on multi-port external print servers. [Source](https://support.hp.com/us-en/document/c02480766)
- CUPS firewall documentation: SNMP (161/UDP) provides status and supply-level information for AppSocket and LPD printers. [Source](https://www.cups.org/doc/firewalls.html)
- Host-based printers that need the maker's computer driver are not supportable by a direct engine; named examples include some HP LaserJets using ZjStream, Canons speaking only UFR II, and CAPT printers. [Source](https://adbnox.com/print/en/guide/)
- The printing protocol is a transport, not a PDL; IPP is the default printing protocol on Android, ChromeOS, Windows (via Mopria), iOS/macOS (via AirPrint) and many Linux distributions. [Source](https://en.wikipedia.org/wiki/List_of_printing_protocols)

### Inferences
- "Works" should always mean: the printer advertised a PDL we can emit, at a resolution it advertised, and the job reached a terminal state - never merely that a TCP port answered.
- Our PCL5/PostScript engine matters most for RAW/LPD/USB-legacy office printers that never expose IPP; for IPP printers, PDF or PWG Raster should be preferred over passthrough because they carry page layout and duplex semantics in-band.
- Capability-driven selection (IPP attributes → PDF/PWG/URF/JPEG/PCL/PS) mirrors what the best open-source apps do; the opposite (fixed PDL) produces the classic garbage output.
- URF is the only AirPrint-required format but is proprietary/undocumented, so full URF support carries legal and technical risk; PDF is usually available instead.
- Certification is a branding path, not a prerequisite for functioning: the same protocols can be implemented without using the marks (see legal section).

### Gaps
- Per-model PDL support cannot be stated without querying each printer; no public registry consolidates `document-format-supported` across models.
- Apple's URF format is not publicly documented; public knowledge is reverse-engineered, so its full feature set is a gap.
- Whether the IPP Everywhere self-certification tools are publicly downloadable in 2026 was not verified.
- Licensing details for PCL/PostScript output in our own engine were not researched.

## What are the most common user complaints about printing apps, and how can we avoid them?

### Takeaway
Complaints cluster into five buckets: printer not found/offline; cropped or mis-scaled output; jobs that spool forever or claim "printing" without output; custom print services not surfacing persistently in Android's dialog; and app fragmentation/accounts. Most are addressable with capability-driven layout, honest status, persistent saved printers and a local-first flow.

### Cited Findings
- Canon Print Service users (Google Play): "original size" cuts at least 3/4" from top and left; printer reported unavailable while idle; endless spooling; says printing but nothing prints; cancelling cycles forever. [Source](https://play.google.com/store/apps/details?hl=en_IN&id=jp.co.canon.android.printservice.plugin)
- HP support community: printing from the standard Android print dialog adds a huge bottom margin and cuts the top of the image, while the same file prints fine from HP Smart. [Source](https://h30434.www3.hp.com/t5/Mobile-Printing-Cloud-Printing/Android-Margin-Issue/td-p/8986349)
- Canon community: TR8620a prints too wide for Letter from Android and chops edges; G7020 loses the left margin only from Android. [Source](https://community.usa.canon.com/t5/Printer-Software-Networking/TR8620a-Android-print-app-does-not-shrink-to-fit/td-p/513221) [Source](https://community.usa.canon.com/t5/Desktop-Inkjet-Printers/G7020-cuts-off-left-margin-when-printing-from-android-phone/td-p/468954)
- Brother Mobile Connect review summary: unreliable printer connection, printers appearing offline, difficult setup/navigation, errors. [Source](https://chrome-stats.com/d/com.brother.mfc.mobileconnect)
- Custom PrintService (Bluetooth/USB receipt printer) appears only after "All printers" every print on Android 12-15; no API to persist a default printer; Chrome's flow assumes Wi-Fi/network printers. [Source](https://stackoverflow.com/questions/79936409/android-printservice-printer-not-shown-in-main-list-without-wifi-any-workaroun)
- Mopria requests location permission only to find Wi-Fi Direct printers (an Android OS requirement) and states it does not track location. [Source](https://mopria.org/faq)

### Inferences
- Margins/cropping: render into the printer's physically printable area (IPP media/margin attributes; `PrinterCapabilitiesInfo` minimum margins in the Android service), never assume zero margins, and show the true printable rectangle in preview. A WYSIWYG preview driven by the same layout engine that generates the PDL would prevent the common "preview fine, print cut" mismatch.
- Garbage/long spool: verify PDL and resolution with the printer before sending; bound job size; stream with timeouts; use IPP job status where available; for 9100 parse PJL USTATUS/JOBS for feedback; never claim success without evidence.
- Honest status: distinguish "sent", "accepted" and "printed" using IPP job-state or PJL/SNMP feedback; show unknown as unknown.
- Persistence: keep saved printers in the app, re-add every discovery session, surface them in our own UI as well as the system dialog, and document the "All printers" workaround for USB/Bluetooth.
- Account friction: require no sign-in for local print/scan.
- The queue serialization and crash-safe journal already in PrintScan Pro directly address the "spool forever" class; make the journal user-visible (what was sent, retry, cancel).

### Gaps
- No large-scale complaint statistics (review sentiment analysis) were found; the complaints cited are individual reviews/posts and may not be representative.
- No 2026 data on Android print-framework bugs beyond the StackOverflow report was found.

## What would a rigorous physical compatibility test matrix look like?

### Takeaway
Treat compatibility as a scoped, evidenced finding per (printer model + firmware + transport + PDL + function), not a brand-level yes/no. The matrix should record exact identity, environment, evidence artifacts and explicit "not verified" states, and publish only what was observed.

### Cited Findings
- Print Use Lab methodology: a compatibility answer is a scoped finding, not an isolated yes/no; record printer edition, task, media and mode; evidence states are Documented (official source), Observed (real test with conditions) and Not verified; "Unknown is not unsupported"; a feature on a neighbouring model is not evidence; duplex print and duplex scan are separate fields. [Source](https://printuselab.com/compatibility-methodology/)
- Compatibility matrices for mixed fleets should list specific models and tested firmware versions with dates and be updated as firmware changes; regional variants can differ. [Source](https://unicoimaging.com/en/insights/firmware-proof-procurement-reduce-fleet-disruption-risk)
- Commercial print labs (QualityLogic, Keypoint Intelligence) test PDL conformance, interoperability, performance, image quality and real-world workflows. [Source](https://www.qualitylogic.com/what-we-test/print-systems/) [Source](https://keypointintelligence.com/labtesting)
- Open-source projects publish tested-model tables with firmware/hardware version, task and notes, and caution that absence from the list does not mean unsupported. [Source](https://github.com/MultiMote/niimbluelib/issues/1)
- USB printing depends on the device exposing IPP-over-USB (USB class 7, subclass 1, protocol 4) or the legacy printer class; Android needs USB host/OTG and per-device permission. [Source](https://github.com/Crescentric-Labs/freeprint) [Source](https://github.com/scholnik123/usb-print-android)
- IPP status attributes include `printer-state` and `printer-state-reasons` (media-needed, toner-low, marker-supply-empty, …), plus supply and tray attributes. [Source](https://pwg.org/ipp/ippguide.html)
- ChromeOS requires IPP Everywhere for printing, IPP-USB for USB-connected devices and TLS 1.2/1.3 for network connections, and Mopria eSCL for scanning - a useful reference profile for what a well-behaved device exposes. [Source](https://developers.google.com/chromeos/peripherals/cc-printer-mfp-v1)

### Inferences
- **Standards-verified (can be asserted from specs, no hardware):** DNS-SD service types and TXT keys, IPP attribute semantics, required conformance formats, eSCL resource paths, Android PrintService contracts. **Needs physical testing:** actual PDL acceptance, margins, duplex mechanics, colour accuracy, scan support, status accuracy, firmware quirks, timeouts.
- Matrix dimensions:
  - Identity: brand, model, market edition/region, serial, firmware version + date.
  - Transports per device: Wi-Fi LAN (IPP, IPPS, RAW 9100, LPD 515), Wi-Fi Direct, USB-OTG (IPP-USB 7/1/4, legacy printer class 7/1/2), Bluetooth (SPP, BLE), Ethernet if present.
  - PDLs per transport: PDF, PWG Raster, URF, JPEG, PCLm, PCL5, PCL6, PostScript, ESC/POS, plus exactly what `document-format-supported` advertised.
  - Functions: mono/colour, simplex/duplex, media sizes (A4, Letter, Legal, 4x6, envelope), page ranges, copies, n-up, fit-to-page, tray, orientation.
  - Scan: eSCL platen/ADF/duplex ADF, WSD, IPP Scan; colour modes, resolutions, output formats (JPEG/PNG/PDF).
  - Status/supplies: IPP state and reasons, marker levels, SNMP Printer MIB.
  - Environment: date, app build, Android version, phone/tablet model, network topology.
  - Evidence per cell: saved `Get-Printer-Attributes` dump, job logs, photo/scan of the physical output, result state (PASS / PARTIAL / FAIL / NOT VERIFIED / NOT SUPPORTED) and defect notes.
- Coverage: 2-3 models per major brand per class (entry inkjet, ink-tank, office laser, large MFP) on current firmware plus one prior version; at least one host-based GDI model to prove graceful failure; receipt/label printers for Bluetooth. Brands to include: HP, Canon, Epson, Brother, Xerox, Ricoh, Konica Minolta, Kyocera, Lexmark, Sharp, Toshiba, Pantum, plus legacy Samsung/Dell.
- Discipline: never fuzz production printers; isolate test devices (malformed 9100 requests can crash printers or print garbage). Never infer from an open port. Re-test after firmware updates and expire old findings.

### Gaps
- No public standard for a "printer app compatibility matrix" exists; this design is synthesized from lab and procurement practice.
- Commercial printer-lab test suites are not publicly documented in detail.

## Which scanning protocols matter for scan-from-printer?

### Takeaway
eSCL (Mopria eSCL / Apple AirScan) is the de facto driverless scan protocol and should be the primary target; WSD/WS-Scan is the Windows fallback; IPP Scan (PWG 5100.17) is the standards-clean but rarely implemented option. Discovery: `_uscan._tcp`/`_uscans._tcp` for eSCL, WS-Discovery for WSD, `_ipp._tcp` with the `_scan` subtype for IPP Scan.

### Cited Findings
- eSCL is an HTTP+XML REST protocol: `GET /eSCL/ScannerCapabilities`, `GET /eSCL/ScannerStatus`, `POST /eSCL/ScanJobs`, then `GET .../NextDocument`; the base path is advertised in discovery and can differ per device. [Source](https://printerarchive.net/tools/escl)
- eSCL is published by Mopria (originally HP); Apple presents it as AirScan and Mopria as Mopria Scan; it is an industry-alliance specification, not an ISO/IETF/W3C standard, available under a click-through licence. [Source](https://printerarchive.net/tools/escl) [Source](https://mopria.org/mopria-escl-specification)
- eSCL discovery uses `_uscan._tcp` (HTTP) and `_uscans._tcp` (TLS) DNS-SD service types; ports vary by vendor (commonly 80/443; Kyocera 9090/9095/9091/9096; Konica Minolta 8081/8082; Toshiba 80/1080/443/10443). [Source](https://writeups.csirt.muni.cz/content/blog/escl/)
- eSCL endpoints are often unauthenticated/unencrypted; Shodan shows >190k devices categorized as printers; push scan can POST to arbitrary URLs (SSRF); fuzzing 9100 can crash devices or print garbage. [Source](https://writeups.csirt.muni.cz/content/blog/escl/)
- WSD/WS-Scan is Microsoft's SOAP/HTTP protocol using WS-Discovery; the specification is public, but hardware implementations are buggier than eSCL according to the sane-airscan author. [Source](https://lpc.events/event/7/contributions/695/attachments/558/986/sane-airscan.pdf)
- IPP Scan Service (PWG 5100.17-2014) binds the PWG Scan semantic model to IPP, uses `/ipp/scan`, is discovered via the `_scan` subtype of `_ipp._tcp`, and requires PDF output; as of 2020 it was not implemented in hardware or software (sane-airscan). [Source](https://ftp.pwg.org/pub/pwg/candidates/cs-ippscan10-20140918-5100.17.pdf) [Source](https://lpc.events/event/7/contributions/695/attachments/558/986/sane-airscan.pdf)
- ChromeOS requires Mopria eSCL for scanner compatibility. [Source](https://developers.google.com/chromeos/peripherals/cc-printer-mfp-v1)
- Mopria says both the Mopria eSCL and Scan specifications are required to certify a product with scanning capabilities. [Source](https://mopria.org/specifications)

### Inferences
- Implement eSCL first and completely: capabilities parsing, platen/ADF/duplex ADF, JPEG/PDF/PNG, resolution/colour modes, status polling, cancel; discover from both service types and honour path/port/TLS from TXT records rather than hard-coding `/eSCL` or port 80.
- Add WSD/WS-Scan only if Windows-centric enterprise devices are a target; it is heavier and buggier.
- IPP Scan is worth a capability probe for future-proofing, not a launch dependency.
- Handle authentication/TLS and warn on plaintext; never auto-push scans to arbitrary destinations.
- eSCL also works over IPP-over-USB, enabling USB scan-from-printer on the same interface as printing.

### Gaps
- No 2026 census of which MFP models implement eSCL vs WSD vs IPP Scan; per-model testing is needed.
- The Mopria eSCL specification is licence-gated; only public summaries were available.
- Whether IPP Scan gained hardware support after 2020 was not verified.

## What are the legal and safety limits of claiming printer compatibility?

### Takeaway
Truthful, narrow compatibility statements are generally lawful under nominative fair use; implying endorsement, using logos/stylized marks, or making brand-wide unverified claims is where risk begins. Mopria and AirPrint marks require membership/certification. Operationally: never treat an open port as evidence, never fuzz production printers, and prefer encrypted transports.

### Cited Findings
- Nominative fair use requires using only as much of the mark as necessary and doing nothing to suggest endorsement; disclaimers help only if prominent; Nespresso sued over prominent "Nespresso Compatible" use. [Source](https://www.theiplawblog.com/2019/05/articles/intellectual-property-litigation/hidden-trademark-landmines-in-comparative-and-compatibility-advertisements/)
- Plain-text compatibility statements are commonly acceptable when they do not imply endorsement; wording like "officially licensed" or "endorsed by" is risky without approval. [Source](https://tmexpress.com/trademark-fair-use/)
- HP: "HP does not object to lawful nominative use of its trademarks to express compatibility … as long as the condition and source of your product are made clear"; the word HP may only be used as necessary to establish compatibility; never reproduce the HP logo. [Source](https://ir.ebaystatic.com/pictures/aw/pics/pdf/us/help/community/vpp/Hewlett-PackardCompany.pdf)
- Mopria certification is available to Mopria members; use of Mopria trademarks accompanies membership. [Source](https://mopria.org/member-benefits)
- AirPrint is an Apple technology licensed to printer manufacturers and print-server developers. [Source](https://developer.apple.com/videos/play/wwdc2016/725/)
- AppSocket/9100 offers no security and is a common attack vector; LPD likewise; IPP supports encryption and authentication. [Source](https://openprinting.github.io/cups/doc/network.html)
- Sending malformed requests to 9100 can crash or hang printers or print garbage; supervise devices when fuzzing; eSCL has DoS, document-exfiltration and SSRF concerns. [Source](https://writeups.csirt.muni.cz/content/blog/escl/)
- An open service port proves only that something listens; data collection should treat ports as hints and merge only fields actually returned by MIB/IPP ("check standard printer services without treating an open port as toner data"). [Source](https://cloudtoner.com/library/discovery)

### Inferences
- Marketing: use per-model statements ("works with [Brand Model], tested on firmware X.Y"); avoid "works with all HP printers"; no brand logos; a visible disclaimer ("Not affiliated with or endorsed by HP/Canon/Epson/Brother"); do not use "AirPrint", "Mopria" or "IPP Everywhere" as certification claims - describe protocol support factually ("uses IPP", "supports eSCL scanning") or say "compatible with AirPrint-capable printers" only if we truly interoperate, and even then carefully.
- Do not name the app "AirPrint …" or "Mopria …"; do not use their logos or badge artwork.
- Safety: default to IPPS when available; warn on plaintext; validate and rate-limit; never fuzz customer printers; offer a clear "unsupported printer" path instead of blasting PCL at an unknown device.
- Publish a compatibility list with firmware versions and dates plus an explicit "not verified" policy - honesty is both a legal shield and a trust feature.

### Gaps
- Apple's trademark guidelines for third-party apps claiming AirPrint capability were not found; legal review is needed.
- Whether marketing names like "PCL" or "PostScript" require HP/Adobe permission was not verified; counsel should check.
- Warranty/liability exposure from a misprint or printer crash was not researched.

## What would make PrintScan Pro best-in-class? (synthesis from the key questions)

### Takeaway
Win on what the 2026 ecosystem leaves open: true multi-transport support (USB-OTG, Bluetooth, RAW/LPD, IPP), capability-driven output instead of a fixed PDL, honest and rich status, scanning in the same app, no account or subscription, and a visible evidence-based compatibility list.

### Cited Findings (what the competition leaves open)
- Android's Mopria-based services do not support USB-OTG or Bluetooth. [Source](https://mopria.org/faq)
- Vendor apps push accounts, cloud and ink subscriptions for their full functionality. [Source](https://www.dialedreviews.com/en/technology/printing-from-a-phone-airprint-mopria-apps-you-can-skip)
- The Android framework's print dialog exposes a narrow capability set and does not persist discovered printers across sessions. [Source](https://developer.android.com/reference/android/print/PrinterCapabilitiesInfo) [Source](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/printservice/PrinterDiscoverySession.java)
- IPP status exposes rich state and supply information that most simple apps do not surface. [Source](https://pwg.org/ipp/ippguide.html)

### Inferences (roadmap)
1. **One local workflow** for print and scan, no account, no cloud, no subscription.
2. **Transport breadth**: Wi-Fi IPP/IPPS, RAW 9100, LPD 515, USB-OTG (IPP-USB first, legacy printer class second), Bluetooth SPP/BLE for receipt/label printers - a combination the platform services do not offer.
3. **Capability-driven PDL choice**: PDF → PWG Raster → URF → JPEG → PCL5/PS fallback, never sending a language the printer did not advertise.
4. **WYSIWYG preview** using the real printable area, with pages/duplex/n-up/scale reflected exactly in the generated output.
5. **Status truth**: IPP `job-state`/`printer-state-reasons`, PJL USTATUS on 9100, SNMP supplies; never fake "printed".
6. **Reliability**: crash-safe journal, per-printer queue serialization, resumable jobs, bounded timeouts - and a user-visible job history.
7. **Scanning as a first-class feature**: eSCL with platen/ADF/duplex, PDF/JPEG output, save/share.
8. **Compatibility transparency**: per-model verified table with firmware versions, explicit "not verified" states, and an in-app diagnostics export for user reports.
9. **PrintService integration plus our own UI** to work around discovery persistence limits.
10. **Security**: IPPS-first, optional certificate pinning, plaintext warnings, no open push-scan destinations.

### Gaps
- The differentiation depends on Mopria/the Android Default Print Service not adding USB/Bluetooth support; monitor each release.
- No user-study evidence was found on which of these differentiators users value most; this ranking is inferred from complaints and feature gaps.
