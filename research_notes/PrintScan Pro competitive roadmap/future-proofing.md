# Future-proofing PrintScan Pro: on-device AI, document standards, Android platform capabilities, sync, security, and engineering risk

> Research notes, current as of 20 December 2026. Findings are tagged **(today)** for shipping capabilities, **(preview/alpha/beta)** where Google marks them as such, and **(speculative)** where a source is forecasting rather than describing. Where no reliable source was found, the item is listed under **Gaps** rather than asserted.

---

## 1. What on-device AI is practical on Android in 2026 for a document app (ML Kit GenAI, Gemini Nano, LiteRT, OCR, translation, summarization, field extraction)?

### Takeaway
Adopt a two-tier architecture: (a) Gemini Nano via the ML Kit GenAI APIs for generative document features, guarded by runtime availability checks and non-AI fallbacks because device coverage is a subset of flagships; (b) LiteRT for the app's own vision models (scan enhancement, 4x upscaling, future OCR/field-extraction models) because it runs on essentially any device with API 24+. OCR remains ML Kit Text Recognition v2, which covers Latin but **not Urdu/Arabic script**, so Urdu OCR is the biggest AI gap for this app.

### Cited Findings
- ML Kit GenAI APIs run Gemini Nano on-device through AICore, the Android system service that manages on-device foundation models; input, inference and output are processed locally and work offline. (today) — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai)
- Gemini Nano device support is explicitly versioned (Nano 2, Nano 3, Nano 4) and enumerated per device: Nano 4 includes Pixel 10/11 series, Samsung Galaxy S25/S26 series (incl. Fold/Flip/TriFold), OnePlus 13/15, OPPO Find X8/X9, Xiaomi 17/15T Pro, Honor Magic 7/8/V5, Motorola Razr 60 Ultra, vivo X200/X300; Nano 3 includes Pixel 9 series and Galaxy S26 at launch; Nano 2 includes Xiaomi 15, POCO F7 Ultra/X7 Pro and others. Availability can vary by RAM configuration, OS version and AICore update status. (today) — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai)
- Direct model access (`com.google.mlkit:genai-prompt` 1.0.0) is GA as of Dec 2026 for text/multimodal prompts, streaming, system instructions, thinking mode, token counting and model selection; prefix caching, session caching, structured output and function calling remain **experimental** behind `@OptIn(ExperimentalGenAiApi::class)`. (today / experimental) — [Prompt API](https://developers.google.com/ml-kit/genai/prompt/android)
- The GenAI Agent API (AgentRunner, tool-calling loops) is offered **in preview with no SLA or deprecation policy**, and requires the device Google account to be in the AICore Developer Preview program. (preview) — [Agent API](https://developers.google.com/ml-kit/genai/agent/android)
- The GenAI Decisions API (typed boolean/choice/score questions with calibrated probabilities) is **alpha**, supported only on devices running Gemini Nano v4 during alpha, and returns `FeatureStatus.UNAVAILABLE` elsewhere. (alpha) — [Decisions API](https://developers.google.com/ml-kit/genai/decision/android)
- Minimum requirements: Android API level 26+, Kotlin 2.0+ (2.1.20 for `genai-agent`), and an **unlocked bootloader is unsupported**; agent workflows require Android 14+ with AICore Developer Preview or production devices with Gemini Nano 4. (today) — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai); [Agent get-started](https://developers.google.cn/ml-kit/genai/agent/android/get-started); [Capawesome summary](https://capawesome.io/blog/how-to-use-gemini-nano-in-a-capacitor-app/)
- AICore enforces a **per-app inference quota**: `ErrorCode.BUSY` (retry with backoff or `retryDelay`) and `ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED` (daily-style limits); **background calls are blocked** for all APIs except Embeddings (`ErrorCode.BACKGROUND_USE_BLOCKED`). (today) — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai)
- The Embeddings API supports background execution and can be paired with AndroidX AppSearch for semantic content search; the task APIs (image description, summarization in 1–3 bullets, proofreading, rewriting) run on a partly different device roster (including Galaxy S25) than direct model access. (today) — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai)
- `getBaseModelName()` returns the active Nano variant (e.g. `nano-v4-fast`); Google warns the same prompt can produce different output across Nano versions, so prompts need re-evaluation per device tier. (today) — [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai); [Model selection](https://developers.google.com/ml-kit/genai/prompt/android/select-model)
- LiteRT is Android's official on-device inference runtime: `CompiledModel` API, CPU/GPU/NPU backends, GPU via ML Drift is ~1.4x faster than the legacy TensorFlow Lite GPU delegate, NPU backends from Google Tensor, Qualcomm, MediaTek and Samsung Exynos; minimum SDK 24. (today) — [Use LiteRT on Android](https://developer.android.com/ai/custom); [LiteRT overview](https://developers.google.com/edge/litert/overview)
- LiteRT in Google Play services removes the runtime from the APK (~8 MB smaller) and auto-updates; NPU acceleration in Play services was "coming soon" as of Oct 2026, while standalone LiteRT already has NPU support. (today) — [LiteRT in Play services](https://developers.google.com/edge/litert/android/play_services)
- LiteRT-LM runs open-weight LLMs and multimodal models on-device; Gemma 4 E2B/E4B LiteRT-LM builds are published in the litert-community Hugging Face collection. (today) — [LiteRT migration blog](https://developers.googleblog.com/upgrading-from-tensorflow-lite-to-litert-for-faster-smaller-more-capable-apps/); [litert-community Android models](https://huggingface.co/collections/litert-community/android-models)
- ML Kit Text Recognition v2 supports Latin, Chinese, Devanagari, Japanese and Korean scripts only; bundled models add ~4 MB per script per architecture versus ~260 KB unbundled via Play services, API 23+. (today) — [Text Recognition v2](https://developers.google.com/ml-kit/vision/text-recognition/v2/android)
- ML Kit Document Scanner provides Google's own scanning UI flow via Play services (~300 KB app impact, API 21+, minimum 1.7 GB device RAM, no camera permission required, fully on-device processing, PDF/JPEG output). (today) — [Document Scanner](https://developers.google.com/ml-kit/vision/doc-scanner/android)
- The ML Kit Document Scanner UI flow and models are delivered through Google Play services, meaning Google's scanner experience is the same engine the built-in scanners use and can be updated independently of the app. (today) — [ML Kit Document Scanner blog](https://android-developers.googleblog.com/2024/02/ml-kit-document-scanner-api.html)

### Inferences
- **Feature selection for PrintScan Pro:** The lowest-risk GenAI features are the ones that degrade gracefully: document title/smart naming, short summaries, proofreading of notes, and semantic search over the local library (Embeddings + AppSearch, which is the only API explicitly designed for background batch work). All can fall back to heuristics on unsupported devices.
- **Field extraction** (receipts, invoices, IDs) is feasible today via the Prompt API with structured output only on capable devices, but structured output is still experimental; on other devices, a deterministic parser (ML Kit OCR + regex/templates) must remain the primary path. For an ID-card copy feature, a template/geometry approach plus OCR of the printed fields is more robust than free-form generation.
- **Avoid agentic features in production** for now: the Agent API is preview-only with no SLA, and a document app cannot depend on AICore Developer Preview enrollment.
- **Upscaling and scan enhancement should stay on LiteRT**, not Gemini Nano: they are vision models, not LLM tasks, and LiteRT's NPU path gives wider hardware coverage than AICore. Use LiteRT in Play services for the smaller APK unless NPU is required at runtime.
- **Gemini Nano coverage is a fallback problem, not an adoption blocker:** always call `checkStatus()` (UNAVAILABLE / DOWNLOADABLE / AVAILABLE), never advertise features by brand or Android version, and record `getBaseModelName()` in telemetry to detect output drift.
- **Quota-aware UX:** because background inference is blocked and per-app quotas exist, long jobs (batch OCR, indexing) must not depend on AICore; schedule them with WorkManager on the app's own engines and reserve Nano for foreground interactions.

### Gaps
- No reliable 2026 source was found on on-device Urdu/Arabic-script OCR quality or the current state of ML Kit Translation (so no claim is made here about whether Google still ships translation models; the app should not assume it).
- Exact RAM thresholds for Gemini Nano availability per OEM are not published; Google only says "RAM configuration" can matter.
- No source found on Urdu support in Gemini Nano or ML Kit GenAI task APIs.
- Real-world accuracy of Nano field extraction on receipts/IDs is not documented; only the API surface is.

---

## 2. Which document standards matter: searchable PDF text layers, PDF/A, PDF/UA accessibility, digital signatures (eIDAS, ESIGN, UETA), long-term archiving?

### Takeaway
Keep PDF output but make it standards-correct: a real searchable text layer (Unicode-mapped invisible OCR text), an optional archival export (PDF/A-2/3 + PDF/UA-1 for PDF 1.7 output; PDF/A-4 + PDF/UA-2 only if writing PDF 2.0), and PAdES-based signatures with long-term validation rather than a picture of a signature. eIDAS is the European anchor; ESIGN/UETA need a separate consent/audit-trail design.

### Cited Findings
- The PDF Association's best-practice guide states: PDF/A-1 with PDF/UA is **not recommended**; PDF/A-2 or PDF/A-3 + PDF/UA-1 is the pairing for PDF 1.7; PDF/A-4 + PDF/UA-2 is the pairing for PDF 2.0. A PDF 1.x document **must not** claim PDF/UA-2 or PDF/A-4, and a PDF 2.0 document **must not** claim PDF/UA-1 or PDF/A-1/2/3. (today) — [Conforming to both PDF/A & PDF/UA](https://pdfa.org/download-area/publications/Conforming-to-both-PDFA-&-PDFUA.pdf)
- The only defined mechanism for declaring PDF/A or PDF/UA conformance is XMP metadata in the document catalog; applications should always validate with up-to-date validation software. (today) — [Conforming to both PDF/A & PDF/UA](https://pdfa.org/download-area/publications/Conforming-to-both-PDFA-&-PDFUA.pdf)
- PDF/UA-2 is ISO 14289-2:2024, built on PDF 2.0 (ISO 32000-2); PDF/A-4 is ISO 19005-4:2020, and a second edition (ISO/DIS 19005-4.2) is in the enquiry phase in 2026. (today) — [ISO 14289-2:2024](https://www.iso.org/standard/82278.html); [ISO/DIS 19005-4.2](https://www.iso.org/standard/86943.html)
- PDF/A-4 has **no "a" conformance level**; it requires Unicode mappings for all fonts, including OCR text from scanned documents, and recommends following PDF/UA for structure. (today) — [Library of Congress FDD on PDF/A-4](https://www.loc.gov/preservation/digital/formats/fdd/fdd000532.shtml)
- PDF/UA-1 and PDF/UA-2 cannot be satisfied by the same bytes: UA-2 requires a `%PDF-2.0` header, namespaced structure elements, `FENote` for footnotes and structural destinations; a UA-1 file cannot simply be re-stamped as UA-2. (today) — [ReflowPDF on PDF/UA-2](https://reflowpdf.com/blog/pdf-ua-2-iso-14289-2)
- veraPDF can report PASS on a UA-2 file with a wrong PDF 1.7 header because the profile checks prohibitions rather than the container version; passing a validator does not prove conformance to every clause. (today) — [ReflowPDF on PDF/UA-2](https://reflowpdf.com/blog/pdf-ua-2-iso-14289-2)
- PAdES is the PDF signature standard; ETSI EN 319 142-2 V1.2.1 (2025-07) defines a CMS-in-PDF profile plus extended PAdES-E-BES, PAdES-E-EPES and **PAdES-E-LTV** levels, where LTV maintains signature validity over the long term with timestamps and revocation information. (today) — [ETSI EN 319 142-2](https://etsi.org/deliver/etsi_en/319100_319199/31914202/01.02.01_60/en_31914202v010201p.pdf)
- eIDAS qualified electronic signatures have the same legal effect as handwritten signatures in the EU; scanner vendors in regulated workflows combine qualified signatures/seals, qualified timestamps and a transfer note, embedding the result in PDF/A-2a or PDF/A-3a for TR-RESCAN-compliant replacement scanning. (today) — [Vision.Toolbox Sign](https://www.vision-bs.de/en/sign.html); [TR-RESCAN evolution (Portiq)](https://portiq.seccommerce.de/wp-content/uploads/2025/09/tr-resiscan-portiq-en.pdf)
- TR-RESCAN is the German BSI technical guideline for replacement scanning (destroy originals after digitization while preserving evidential value); it requires authenticated scan operators, audit trails and signed hash trees with qualified timestamps for long-term evidence. (today) — [TR-RESCAN evolution (Portiq)](https://portiq.seccommerce.de/wp-content/uploads/2025/09/tr-resiscan-portiq-en.pdf)
- Consumer-facing EUDI wallet applications already scan paper and sign the resulting PDF with PAdES plus a trusted timestamp over NFC eID cards (the wallet product itself notes it is not certified). (today, product example) — [CodeB Wallet scanning](https://myeudi.app/en/scan-and-sign.html); [EUDI wallet paper scanning](https://myeudi.app/en/scanner-paper-eudi-wallet.html)
- National eID apps (e.g. Slovakia's eIDENTITA) create PAdES or ASiC-E XAdES signatures with NFC-based eID cards and distinguish "certified" (with timestamp) from handwritten-style signatures. (today) — [eIDENTITA user guide](https://eidas.minv.sk/download/files/android/Prirucka_eIDENTITA.pdf)

### Inferences
- **Minimum viable standards stack for PrintScan Pro:** (1) searchable PDF with invisible OCR text (render mode 3) and correct `ToUnicode` CMaps so copy/search/accessibility work; (2) an "Archive copy" export producing PDF/A-2b or PDF/A-3b (PDF 1.7) plus optional PDF/UA-1 tagging (reading order, headings, alt text for images) validated by veraPDF in CI; (3) PAdES-B signatures with a timestamp, upgrading to PAdES-E-LTV when the app can retrieve revocation data.
- **Do not claim PDF/A or PDF/UA conformance in UI unless a validator passes the file.** The ReflowPDF finding that veraPDF can pass a non-conforming file shows that "validator green" is necessary but not sufficient; test with a real corpus.
- **PDF/A-4/UA-2 adoption can wait**, because it requires writing PDF 2.0 and Android PDF libraries may still emit 1.7; keep the export layer pluggable so the profile can switch when the toolchain supports PDF 2.0.
- **Long-term archiving is a feature for pro users** (legal, government, healthcare): a signed PDF must remain verifiable after certificate expiry, which is exactly what LTV addresses; a visual signature stamp provides no integrity and should be labeled as such.
- **US e-signature law (ESIGN/UETA)** is about intent, consent and records retention, not cryptography; if PrintScan Pro adds "sign this PDF", it needs a consent flow and audit trail in addition to any crypto signature.

### Gaps
- No source was fetched this pass for ESIGN (15 U.S.C.) or UETA specifics; the eIDAS material is covered, the US framework is not.
- Current veraPDF release/version and its PDF/UA-2 coverage were not verified.
- No source on which PDF-writing libraries on Android/Kotlin support PDF/A or tagged PDF today (tooling feasibility is unverified).

---

## 3. Which Android platform features should the app adopt (SAF/DocumentsProvider, print framework, predictive back, adaptive layouts, widgets, quick settings tiles, shortcuts, share targets)?

### Takeaway
Highest leverage: become a first-class citizen of the system document and print flows (DocumentsProvider, share targets, PrintService), and complete the mandatory adaptive-layout and predictive-back migrations now (Android 16/17 enforce them). Surface integrations (widgets, tiles, shortcuts, Continue On) are optional multipliers. Widgets/tiles/shortcuts were not researched this pass.

### Cited Findings
- For apps targeting Android 16 (API 36) or higher, predictive back animations are enabled by default and `onBackPressed`/`KEYCODE_BACK` are no longer dispatched; `android:enableOnBackInvokedCallback="false"` is a temporary opt-out. (today) — [Behavior changes: Android 16](https://developer.android.com/about/versions/16/behavior-changes-16)
- On Android 16, for apps targeting 36, orientation, resizability and aspect-ratio restrictions are ignored on displays with smallest width >= 600dp; the opt-out will not apply when targeting API 37. (today) — [Behavior changes: Android 16](https://developer.android.com/about/versions/16/behavior-changes-16); [Android 16 notes (CarlosDev)](https://nullkdev.github.io/notes/android-16/)
- Window size classes: compact < 600dp, medium 600–840dp, expanded 840–1200dp, large 1200–1600dp, extra-large >= 1600dp; compute with `currentWindowAdaptiveInfo()`. (today) — [Use window size classes](https://developer.android.com/develop/adaptive-apps/guides/use-window-size-classes)
- `NavigableListDetailPaneScaffold` and `NavigableSupportingPaneScaffold` provide adaptive list-detail/supporting-pane layouts with built-in predictive back animations. (today) — [Build a list-detail layout](https://developer.android.com/develop/adaptive-apps/guides/list-detail); [Supporting pane](https://developer.android.com/develop/adaptive-apps/guides/build-a-supporting-pane-layout)
- Material Adaptive is integrated with Navigation 3 scenes (e.g. `ListDetailScene`) so layout and back behavior come from navigation state (Google I/O 2026 talk). (today) — [Material adaptive apps talk](https://www.youtube.com/watch?v=zRBi6oBtpoo)
- The print framework's `PrintService` discovers printers and processes spooled print jobs (`PrintJob.getDocument()` → `PrintDocument.getData()` → `start()`/`complete()`/`fail()`); printers are not persisted across discovery sessions, and all callbacks run on the main thread. (today) — [PrintService API](https://developer.android.com/reference/android/printservice/PrintService)
- A print service must be declared with `android.permission.BIND_PRINT_SERVICE` and the `android.printservice.PrintService` intent filter; settings and add-printer activities must be exported and can be protected with `START_PRINT_SERVICE_CONFIG_ACTIVITY`. (today) — [PrintService API](https://developer.android.com/reference/android/printservice/PrintService)
- Custom-document printing uses a `PrintDocumentAdapter` to lay out pages according to user/print options. (today) — [Printing custom documents](https://developer.android.com/training/printing/custom-docs)
- SAF `DocumentsProvider` roots surface in every app's file picker; a provider needs `MANAGE_DOCUMENTS` permission, `exported=true`, `grantUriPermissions=true` and the `DOCUMENTS_PROVIDER` intent filter; other apps get access only via URI grants issued by DocumentsUI. (today) — [Create a custom document provider](https://developer.android.com/guide/topics/providers/create-document-provider)
- In a measured Pixel 10 / Android 17 test, a third-party SAF root appeared inside other apps' file pickers but Files by Google did not expand it inline (it just launched the app), and DocumentsUI has no launcher icon. (today) — [zenn.dev DocumentsProvider SMB write-up](https://zenn.dev/poporpepopo/articles/android-documentsprovider-smb?locale=en)
- The Android Sharesheet is the recommended share UX; direct-share targets use `ShortcutManagerCompat` sharing shortcuts, custom actions are supported on Android 14+, and apps should not build their own share-target list. (today) — [Send data to other apps](https://developer.android.com/develop/ui/compose/sharing/send)
- `FileProvider` + temporary URI permissions is the only secure way to hand a file to another app. (today) — [Sharing a file](https://developer.android.com/training/secure-file-sharing/share-file)
- Continue On (Android 17, API 37) provides per-activity cross-device handoff: `setHandoffEnabled(true, params)`, `onHandoffActivityDataRequested()` returning `HandoffActivityData` (component name, extras < 50 KB, optional fallback URI); Google explicitly says not to include sensitive or personally identifiable data. (today) — [Continue On](https://developer.android.com/develop/better-together/continue-on); [Enable handoff](https://developer.android.com/develop/better-together/continue-on/enable-support)
- Continue On requires both devices on Android 17+, the same Google account, Bluetooth on and the same Wi-Fi network (host-isolated enterprise networks can block it). (today) — [Continue On setup](https://developer.android.com/develop/better-together/continue-on/setup)
- Quick Share now supports tap-to-share on Pixel 6+ (Aug 2026), rolling out to Samsung foldables and more devices. (today) — [Tap to share](https://blog.google/products-and-platforms/platforms/android/tap-to-share-android/)

### Inferences
- **DocumentsProvider is the strongest retention play for a document manager:** once PrintScan Pro exposes its library as a SAF root, every other app's "open/attach" picker can see it, which turns the app into the on-device document hub. Note the measured caveat that Files by Google may not expand the root inline.
- **Keep the PrintService first-class:** it is a differentiator (few scanner apps print directly) and the API is stable, but the Android 16/17 adaptive and back changes affect its settings activities too.
- **Register as a share target** for `image/*` and `application/pdf` (`ACTION_SEND`/`ACTION_SEND_MULTIPLE`) so "scan from any app" and "print/annotate this PDF" flows land in PrintScan Pro; also respond to `ACTION_OPEN_DOCUMENT`/`ACTION_CREATE_DOCUMENT` where appropriate.
- **Migrate back handling and layouts now:** target 36/37, replace `onBackPressed` with `OnBackPressedDispatcher`/predictive back, and adopt `NavigableListDetailPaneScaffold` for tablet/foldable document review (list of documents + page detail) to get predictive-back animations for free.
- **Continue On is a plausible "scan on phone, edit on tablet" continuity path**, but it is Android 17-only and passes only small, non-sensitive extras; documents must move via encrypted sync or Quick Share, not through handoff extras.

### Gaps
- Widgets (Glance), quick settings tiles, and app shortcuts were not researched this pass; no 2026 sources were collected for them.
- No source found on current Android print framework changes in 2026 beyond the stable API reference.
- No verified source on DocumentsProvider behavior across OEM file managers beyond the single Pixel 10 measurement.

---

## 4. Cross-device continuity and cloud sync for document apps, and privacy-preserving options (E2EE sync, user-owned Drive, WebDAV)

### Takeaway
Continuity is becoming an OS feature (Continue On/Handoff, Quick Share), while sync remains a trust decision. For a privacy-first scanner, the right architecture is an adapter-based sync layer over **user-owned storage** (SAF folder, WebDAV, S3-compatible) with client-side end-to-end encryption, plus local/Quick Share transfer, rather than building a proprietary cloud.

### Cited Findings
- Continue On enables an app activity to move between Android devices (phone→tablet/Googlebook) with app-to-app deep link, web fallback, or direct-to-web handoff. (today) — [Continue On](https://developer.android.com/develop/better-together/continue-on)
- Cross-device services (Quick Share, internet sharing, Continue activity) require supported Android 11+ devices signed into the same Google account; the Continue activity hub is rolling out through Google Play Services on Android 17. (today) — [Cross-device services](https://www.android.com/articles/cross-device-services-and-smartphone-integration/); [Android Authority rollout report](https://www.androidauthority.com/android-cross-device-continue-activity-rollout-3711442/)
- Cryptomator for Android can open encrypted vaults stored natively on Dropbox, Google Drive, OneDrive, pCloud, S3, local storage and other apps' storage spaces, or via WebDAV on providers without native support. (today) — [Cryptomator supported cloud services](https://docs.cryptomator.org/misc/supported-cloud-services/)
- Privacy-preserving storage guidance recommends E2EE providers (or Cryptomator over a normal provider) because most online document platforms like Google Drive do not support end-to-end encryption and the provider can read content. (today) — [Privacy Guides: document collaboration](https://www.privacyguides.org/en/document-collaboration/); [Privacy Guides: cloud storage](https://www.privacyguides.org/en/cloud/)
- Peergos encrypts files client-side with keys that never leave the device, hides metadata (names, sizes, structure), supports WebDAV bridging on desktop, and uses hybrid X25519 + MLKEM-1024 for sharing (post-quantum). (today) — [Peergos features](https://peergos.org/features)
- S3Drive and Filen offer zero-knowledge E2EE storage; S3Drive is rclone-compatible and works over any S3 provider plus WebDAV/SFTP via rclone. (today) — [S3Drive](https://s3drive.app/); [Filen](https://filen.io/)
- A concrete app-level pattern (SoloMD) does WebDAV E2EE sync with Argon2id key derivation and XChaCha20-Poly1305, and warns that a forgotten passphrase makes the vault unrecoverable. (today) — [SoloMD sync docs](https://solomd.app/docs/sync/)
- Sync.com exposes E2EE files over a local WebDAV server so desktop tools can access them while encryption/decryption happens on the user's machine. (today) — [Sync.com WebDAV](https://www.sync.com/linux)

### Inferences
- **Recommended sync architecture:** an interface with pluggable backends: (1) SAF folder (works with the user's own Drive, Nextcloud, local SD/USB); (2) WebDAV; (3) S3-compatible; (4) LAN direct. Encrypt each document (and its filename/metadata) on the device before upload, using a key hierarchy: random vault key wrapped by a passphrase-derived key (Argon2id) and optionally by a Keystore biometric key. This means the storage provider only ever sees ciphertext.
- **"Cloud sync" for a privacy-first app should mean "sync to storage the user already trusts",** not a new account system. This also avoids GDPR/data-processor burden and keeps the offline-first promise.
- **Metadata is the leak:** filenames like "passport_2026.pdf" and folder structure reveal as much as content; encrypt names and pad sizes where feasible (Peergos is the reference model).
- **Continuity vs. sync:** use Continue On only for UI state (open document id, page number, scroll position), and move bytes via Quick Share or encrypted sync; never put document content or credentials in handoff extras (Google's own guidance).
- **Recovery UX is a security decision:** with E2EE, a lost passphrase means lost documents; offer a recovery key (e.g. BIP-39-style phrase) and make the trade-off explicit.

### Gaps
- Android's built-in Auto Backup behavior for app-private files and its interaction with an encrypted vault was not researched this pass.
- Google Drive app-specific folder behavior/API limits from Android were not researched.
- No source found on cross-device clipboard or "Continue On" support for files (only activity data).

---

## 5. What security features will users expect (encrypted vault, biometric lock, redaction, secure delete)?

### Takeaway
Expectations are converging on a real encrypted vault with biometric unlock bound to Keystore keys, screenshot protection, and honest redaction/secure-delete semantics. The differentiator is doing these correctly: a biometric prompt that merely returns a boolean is a speed bump, and drawing black boxes over a PDF does not redact the text layer.

### Cited Findings
- `BIOMETRIC_STRONG` (Class 3) can unlock Keystore keys; `BIOMETRIC_WEAK` cannot; use `setUserAuthenticationRequired(true)` with `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)`, `setInvalidatedByBiometricEnrollment(true)`, pass a `CryptoObject` to `BiometricPrompt`, and handle `KeyPermanentlyInvalidatedException`. (today) — [BiometricPrompt + Keystore guide](https://chartmann1590.github.io/homelab-the-right-way/posts/android-biometric-prompt-cryptoobject-keystore/)
- A biometric prompt whose success callback only flips a boolean protects nothing: "the data behind the screen was never protected at all". (today) — [BiometricPrompt + Keystore guide](https://chartmann1590.github.io/homelab-the-right-way/posts/android-biometric-prompt-cryptoobject-keystore/)
- `androidx.security:security-crypto` is deprecated and Google shipped no replacement; the working pattern is a Keystore-backed AES-256-GCM layer with a streaming file vault and biometric/PIN unlock. (today) — [Secure Vault Starter Kit write-up](https://needsolutions.net/apps/secure-vault-starter-kit/index.html)
- An open-source vault (Vault-Zero) uses a random 256-bit vault key, per-record AES-256-GCM with AAD, Argon2id (128 MiB, 3 iterations) for the key envelope, a BIP-39 recovery kit, per-use biometric unlock via Keystore + `BiometricPrompt.CryptoObject` invalidated on re-enrollment, SAF-only encrypted backups, and declares no `INTERNET` permission. (today) — [Vault-Zero](https://github.com/cipherwell/Vault-Zero)
- Another vault implementation stores a master password encrypted under a biometric-bound Keystore key, with `setUserAuthenticationRequired(true)` and `setInvalidatedByBiometricEnrollment(true)` so adding a fingerprint destroys the key. (today) — [darkVault encryption docs](https://github.com/scap3sh4rk/darkVault/blob/main/docs/encryption.md)
- A photo-vault case study streams files through AES-256-GCM in 4 KB segments, blocks screenshots and hides content from recents, and offers a decoy vault with a second passcode. (today) — [SecureVault case study](https://yuvarajvodiboina.in/work/securevault/)
- AICore is designed to isolate each request and does not store input or output after processing; Private Compute Services APIs must demonstrate privacy-centric behavior. (today) — [Gemini Nano](https://developer.android.com/ai/gemini-nano); [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai)

### Inferences
- **Vault design for PrintScan Pro:** an "IDs & receipts" vault with a per-use biometric-bound key (CryptoObject), `FLAG_SECURE` on preview screens, and keys invalidated when biometrics change. Store ciphertext in app-private storage, stream-encrypt large PDFs, and keep thumbnails encrypted too.
- **Redaction must be destructive:** remove both the image region and the underlying text/glyph objects, then rebuild the PDF (rasterize the affected pages if necessary), because a searchable text layer will otherwise still contain the redacted string. A visual black box is not redaction.
- **Secure delete on flash is not overwriting:** the reliable primitive is crypto-erase (delete the per-file key) plus relying on file-based encryption; overwrite-based "secure delete" is unreliable on flash storage with wear leveling. Present it honestly in UI.
- **Export/share warnings:** stripped metadata (GPS, author, device) should be the default for shared scans; keep originals in the vault.
- **AI privacy claim:** Nano features keep inference local (AICore), which aligns with the app's privacy positioning, but quota/background constraints mean you cannot silently batch-process documents in the background with AICore.

### Gaps
- No standards source fetched on PDF redaction validation (whether veraPDF can verify redaction); no source on Android MediaStore trash behavior; no benchmark on secure deletion on flash.
- No 2026 source on screenshot-blocking APIs beyond `FLAG_SECURE` in the case study.

---

## 6. Which technical investments reduce risk (baseline profiles, crash reporting, feature modules, screenshot tests, CI)?

### Takeaway
Baseline + startup profiles, crash/ANR telemetry, and a modularized app with CI-driven screenshot/golden tests are the highest-ROI investments. The app's stated lack of crash reporting is the biggest blind spot: without it, regressions in a scanning pipeline are invisible in the field.

### Cited Findings
- Baseline Profiles improve code execution speed by about 30% from first launch by AOT-compiling critical user journeys; Startup Profiles additionally optimize DEX layout at build time; using both is recommended. (today) — [Baseline Profiles overview](https://developer.android.com/topic/performance/baselineprofiles/overview)
- Profiles are generated with Macrobenchmark's `BaselineProfileRule`, installed only for release builds, capped at 1.5 MB, and should cover real critical user journeys with startup paths marked `includeInStartupProfile = true`; TTID and TTFD are the metrics to watch. (today) — [Create Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/create-baselineprofile); [App startup analysis](https://developer.android.com/topic/performance/appstartup/analysis-optimization)
- Play Console's Android vitals tracks user-perceived crash rate, ANR rate, excessive battery usage and excessive partial wake locks as core vitals that affect visibility. (today) — [Leveling guide for performance](https://developer.android.com/blog/posts/leveling-guide-for-your-performance-journey)
- Field telemetry APIs: `ApplicationStartInfo` and `ProfilingManager` (API 35) and `ApplicationExitInfo` (API 30) allow startup metrics, on-demand traces and exit-reason analysis without third-party SDKs. (today) — [Leveling guide for performance](https://developer.android.com/blog/posts/leveling-guide-for-your-performance-journey)

### Inferences
- **Concrete roadmap:** (1) turn on Play Console vitals/crash reporting first (free, zero SDK), then add a privacy-screenable crash reporter (self-hosted or with PII scrubbing) because many users are offline-first and Play vitals only covers Play installs; (2) add a `baselineprofile` module covering cold start, scan capture, and document open; (3) split `:core`, `:scan`, `:ocr`, `:pdf`, `:print`, `:vault`, `:ui` feature modules to cut build times and enable dynamic delivery of optional AI models; (4) add Compose screenshot tests (e.g. Roborazzi or the Compose preview screenshot testing tool) including RTL/Urdu locale and tablet window sizes; (5) CI: unit tests + screenshot tests + veraPDF validation of exported PDFs + Macrobenchmark on a physical device or a managed device on a CI runner (the local machine has no emulators per environment policy, but CI can host virtual devices).
- **Golden-file corpus:** keep a set of scanned-page fixtures (Latin, Urdu, receipts, IDs) and assert OCR text/PDF structure outputs, so OCR or PDF changes cannot silently regress.
- **Feature modules also contain risk:** an AI module that depends on Gemini Nano must be optional and dynamically deliverable, since Play services and AICore availability differ per device.

### Gaps
- No 2026 sources fetched on the current state of Compose screenshot testing tooling, Gradle Managed Devices, or feature-module guidance; the above tooling recommendations are inferences from general practice, not cited findings.
- No data on crash-free rate benchmarks for document apps.

---

## 7. What are the biggest threats and opportunities (Google/Apple bundling scanners, AI agents reading documents, PDF becoming less relevant)?

### Takeaway
The baseline scanner is now free and bundled (Google Drive/Files, Apple Notes), so PrintScan Pro cannot compete on basic capture; it must win on privacy-first pro workflows (printing, IDs, signatures, archival PDF), Urdu/RTL, and AI that runs locally. AI agents shift value toward clean, structured, machine-readable text output, which favors apps that produce good text layers and can export structure (Markdown/JSON), not away from PDF.

### Cited Findings
- Wirecutter (updated June 2026): built-in scanning in Apple Notes and Google Drive/Files is good enough for occasional scans; Adobe Scan remains the favorite dedicated app for OCR, editing and free features. (today) — [Wirecutter: best mobile scanning apps](https://www.nytimes.com/wirecutter/reviews/best-mobile-scanning-apps/)
- Google Drive's scanner saves to Drive (cloud), while Files by Google's scanner keeps PDFs on-device in a dedicated folder; both rely on the ML Kit document scanner, which runs entirely on the phone. Apple's Notes scanner syncs to iCloud, and E2EE applies only with Advanced Data Protection. (today) — [Where do scanner app documents go](https://pdfkami.com/en/blog/scanner-apps-where-do-your-documents-go/)
- Microsoft Lens stopped scanning on 9 March 2026 and was replaced by the OneDrive scanner; Genius Scan is free to scan, $39.99/yr for searchable PDFs and smart naming; Adobe Scan is free with limited OCR. (today) — [The Drive AI comparison (Oct 2026)](https://thedrive.ai/blog/best-document-scanner-app-for-iphone-android)
- Dedicated apps still beat built-ins on OCR accuracy for degraded documents (handwriting, low-contrast faxes, crumpled receipts), batch processing and enhancement; super-resolution models can hallucinate plausible characters, so human verification remains necessary. (today) — [dopepics: best AI document scanner 2026](https://dopepics.io/knowledge/what_is_the_best_ai_document_scanner_app_in_2026.php)
- The mobile scanner app market is small and the estimates conflict: USD 1.05B in 2026 growing to 2.108B by 2035 at 8.1% CAGR (Business Research Insights) vs USD 1.36B in 2025 → 1.62B in 2026 → 7.54B by 2035 at 18.62% (Global Growth Insights) vs USD 858M in 2026 → 1.625B in 2035 at 6.59% (Market Growth Reports). (speculative/estimates) — [Business Research Insights](https://www.businessresearchinsights.com/market-reports/mobile-scanner-apps-market-120527); [Global Growth Insights](https://www.globalgrowthinsights.com/market-reports/mobile-scanner-apps-market-123980); [Market Growth Reports](https://www.marketgrowthreports.com/market-reports/mobile-scanner-apps-market-112667)
- The same market research notes privacy concerns, subscription resistance and built-in scanning as headwinds. (estimate) — [Global Growth Insights](https://www.globalgrowthinsights.com/market-reports/mobile-scanner-apps-market-123980)
- How LLM APIs read PDFs: Anthropic converts each page to an image and extracts text alongside; OpenAI extracts text and page images for image-capable models; Gemini extracts embedded text alongside page images. A scanned PDF with no text layer gives a model only page images. (today) — [PDF vs Markdown for AI](https://noteline.io/blog/pdf-vs-markdown-for-ai)
- Markdown is read as plain text (no layout or chart context), costs fewer tokens, is editable by agents and diffable; PDF is better when layout, charts, scans or page-level quoting matter. (today) — [PDF vs Markdown for AI](https://noteline.io/blog/pdf-vs-markdown-for-ai)
- A controlled paired-format RAG benchmark found neither PDF nor Markdown dominates: Markdown had higher hit@1 (0.875 vs 0.792) and MRR (0.938 vs 0.892), concentrated in definition and table questions, while PDF won on factual questions; the difference was not statistically significant (McNemar p=0.289). (today, preprint) — [Zenodo paired-format benchmark](https://doi.org/10.5281/zenodo.21829015)
- LlamaIndex argues Markdown is the practical default for document parsing because it preserves headings, reading order and tables well enough for retrieval. (today) — [LlamaIndex: Markdown is all you need](https://www.llamaindex.ai/blog/markdown-is-all-you-need)
- The LF AI & Data Foundation has a working group on **DocLang**, an AI-friendly document format backed by IBM, NVIDIA, Red Hat, ABBYY, HumanSignal and Forgis, arguing PDF/Markdown/HTML/LaTeX lose structure or are ambiguous for AI. (today, early-stage) — [The Register: DocLang](https://www.theregister.com/ai-and-ml/2026/06/16/a-modest-proposal-reformat-everything-to-make-documents-more-palatable-to-ai/5255938)
- Experiment: Claude reads PDFs up to 100 pages as text + page image and longer PDFs as text only; converting to Markdown saved little and lost charts/comments, while Markdown helped for content written for AI in the first place. (today) — [The Distillation: should you convert files to Markdown](https://www.generalpurpose.com/the-distillation/should-you-convert-files-to-markdown-for-claude)

### Inferences
- **Bundling is the baseline threat, not a differentiator:** Google's and Apple's scanners are free, good enough, and feed their clouds. The counter-positioning is explicit privacy ("your scans never leave the device"), pro features the built-ins lack (direct printing, ID cards, PDF page tools, archival exports, Urdu), and a one-time or fair price against subscription fatigue.
- **Microsoft Lens' shutdown is a warning:** mid-market standalone scanners get absorbed by platform suites; surviving requires either a pro niche or an OS-independent data promise (local files, open formats, no lock-in).
- **AI agents are an opportunity, not only a threat:** if agents increasingly read documents, the app that produces clean text layers, correct reading order, and exports to Markdown/JSON with tables preserved becomes more valuable. A "share as AI-ready text" export (Markdown/JSON with page anchors) is a low-cost, on-device feature that rides this wave.
- **PDF is not going away; it is becoming the container for scans and signed records** while Markdown/JSON become the working format for AI. The benchmark showing no dominant format supports supporting both rather than betting on one.
- **AI super-resolution risk is real for a scanner:** hallucinated characters in an upscaled scan can change a number on an invoice. Keep the original image, mark enhanced output as enhanced, and never run enhancement before OCR without testing both paths.

### Gaps
- No reliable data on scanner-app revenue, download share or retention; the three market reports conflict by more than 2x on 2026 size, so their figures should not be quoted as fact.
- No data found on adoption of AI-agent document workflows or on enterprise procurement of scanner apps.
- No 2026 source on Google's/Apple's roadmaps for their built-in scanners (all statements about bundling are based on current product behavior).
