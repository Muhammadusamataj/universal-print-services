/* PrintScan Pro - interactive UI/UX prototype (no framework, no build step). */

const T = {
  en: {
    appName: "PrintScan Pro", home: "Home", files: "Files", tools: "Tools", printers: "Printers", settings: "Settings",
    search: "Search scans, PDFs, or OCR text…", scanDoc: "Scan Doc", idCard: "ID Card", importPdf: "Import PDF",
    quickPrint: "Quick Print", recent: "Recent", viewAll: "View all", ready: "Ready", change: "Change",
    scanFromPrinter: "Scan from printer", available: "Available", scan: "Scan", more: "More options",
    open: "Open", print: "Print", share: "Share", rename: "Rename", delete: "Delete", vault: "Vault",
    sort: "Sort", date: "Date", name: "Name", size: "Size", grid: "Grid", list: "List", select: "Select",
    all: "All", invoices: "Invoices", work: "Work", pages: "pages", of: "of", export: "Export",
    ocr: "OCR", info: "Document info", merge: "Merge", addPages: "Add pages", pdfA: "PDF/A", compress: "Compress",
    password: "Password", save: "Save", cancel: "Cancel", close: "Close", copy: "Copy", retry: "Retry",
    errTitle: "Something went wrong", errBody: "The action could not be completed. Check the connection and try again.",
    emptyTitle: "Nothing here yet", emptyBody: "Your documents and tools will appear here.",
    printing: "Printing…", printSettings: "Print settings", job: "Print job", paper: "Paper", copies: "Copies",
    quality: "Quality", duplex: "Two-sided", scale: "Scale", nup: "Pages per sheet", color: "Colour",
    cancelOnPrinter: "Cancel on printer", checkStatus: "Check printer status", printerTitle: "Printers",
    savedPrinters: "Saved printers", foundPrinters: "Printers on your Wi-Fi", addPrinter: "Add printer",
    serviceTitle: "Print from other apps too", serviceBody: "Turn on PrintScan Pro in Android's printing settings to print from WhatsApp, Gallery, Chrome and more.",
    enable: "Enable", updates: "Updates", pro: "Pro", drive: "Google Drive backup", sync: "Encrypted sync",
    support: "Support", appearance: "Appearance", light: "Light", dark: "Dark", system: "System",
    language: "Language", about: "About", diagnostics: "Diagnostics", usage: "Usage data",
    history: "Print history", onboardingTitle: "Welcome to PrintScan Pro",
    onboardingBody: "Scan paper documents, sign them, and print directly to printers on your network.",
    allow: "Allow", deny: "Don't allow", step1: "1. Connect to the same Wi-Fi as your printer.",
    step2: "2. Add your printer once; the app finds it.", step3: "3. Scan, sign, print - all from one place.",
    vaultTitle: "Vault", vaultBody: "Documents are encrypted on this phone.", unlock: "Unlock", restore: "Restore",
    confirmLock: "Confirm your screen lock to open the vault.", merged: "Merged", compressed: "Compressed",
    imported: "Imported", selected: "Selected", back: "Back", page: "Page", pagesShort: "pages",
    dummyInvoice: "Tax Invoice 2026.pdf", dummyPassport: "Passport Copy.pdf", dummyLease: "Office Lease.pdf",
    today: "Today, 10:15", yesterday: "Yesterday", printed: "Printed", bw: "B&W",
  },
  ur: {
    appName: "پرنٹ اسکین پرو", home: "ہوم", files: "فائلیں", tools: "ٹولز", printers: "پرنٹرز", settings: "سیٹنگز",
    search: "اسکینز، PDFs یا OCR متن تلاش کریں…", scanDoc: "اسکین", idCard: "شناختی کارڈ", importPdf: "PDF درآمد",
    quickPrint: "فوری پرنٹ", recent: "حالیہ", viewAll: "سب دیکھیں", ready: "تیار", change: "تبدیل کریں",
    scanFromPrinter: "پرنٹر سے اسکین", available: "دستیاب", scan: "اسکین", more: "مزید اختیارات",
    open: "کھولیں", print: "پرنٹ", share: "شیئر", rename: "نام بدلیں", delete: "ڈیلیٹ", vault: "والٹ",
    sort: "ترتیب", date: "تاریخ", name: "نام", size: "سائز", grid: "گرڈ", list: "فہرست", select: "منتخب",
    all: "سب", invoices: "انوائسز", work: "کام", pages: "صفحات", of: "از", export: "ایکسپورٹ",
    ocr: "OCR", info: "دستاویز کی معلومات", merge: "ضم", addPages: "صفحات شامل", pdfA: "PDF/A", compress: "کمپریس",
    password: "پاس ورڈ", save: "محفوظ", cancel: "منسوخ", close: "بند", copy: "کاپی", retry: "دوبارہ",
    errTitle: "کچھ غلط ہو گیا", errBody: "کام مکمل نہیں ہو سکا۔ کنکشن دیکھ کر دوبارہ کوشش کریں۔",
    emptyTitle: "ابھی کچھ نہیں", emptyBody: "آپ کی دستاویزات اور ٹولز یہاں آئیں گے۔",
    printing: "پرنٹ ہو رہا ہے…", printSettings: "پرنٹ سیٹنگز", job: "پرنٹ جاب", paper: "کاغذ", copies: "کاپیاں",
    quality: "کوالٹی", duplex: "دونوں طرف", scale: "سائز", nup: "ایک شیٹ پر صفحات", color: "رنگ",
    cancelOnPrinter: "پرنٹر پر منسوخ", checkStatus: "پرنٹر کی حالت دیکھیں", printerTitle: "پرنٹرز",
    savedPrinters: "محفوظ پرنٹرز", foundPrinters: "آپ کے Wi-Fi پر پرنٹرز", addPrinter: "پرنٹر شامل کریں",
    serviceTitle: "دوسری ایپس سے بھی پرنٹ کریں", serviceBody: "اینڈرائیڈ کی پرنٹنگ سیٹنگز میں پرنٹ اسکین پرو آن کریں تاکہ WhatsApp، گیلری، Chrome وغیرہ سے پرنٹ ہو سکے۔",
    enable: "آن کریں", updates: "اپ ڈیٹس", pro: "پرو", drive: "گوگل ڈرائیو بیک اپ", sync: "انکرپٹڈ سنک",
    support: "سپورٹ", appearance: "ظاہری شکل", light: "لائٹ", dark: "ڈارک", system: "سسٹم",
    language: "زبان", about: "ایپ کے بارے میں", diagnostics: "ڈائیگناسٹکس", usage: "استعمال کا ڈیٹا",
    history: "پرنٹ ہسٹری", onboardingTitle: "پرنٹ اسکین پرو میں خوش آمدید",
    onboardingBody: "کاغذی دستاویزات اسکین کریں، سائن کریں اور نیٹ ورک کے پرنٹر پر سیدھا پرنٹ کریں۔",
    allow: "اجازت دیں", deny: "اجازت نہ دیں", step1: "1۔ اسی وائی فائی سے جڑیں جس پر پرنٹر ہے۔",
    step2: "2۔ پرنٹر ایک بار شامل کریں؛ ایپ خود ڈھونڈ لیتی ہے۔", step3: "3۔ اسکین، سائن، پرنٹ - ایک ہی جگہ۔",
    vaultTitle: "والٹ", vaultBody: "دستاویزات اس فون پر انکرپٹڈ رہتی ہیں۔", unlock: "اَن لاک", restore: "واپس لائیں",
    confirmLock: "والٹ کھولنے کے لیے اسکرین لاک کی تصدیق کریں۔", merged: "ضم شدہ", compressed: "کمپریسڈ",
    imported: "درآمد شدہ", selected: "منتخب", back: "واپس", page: "صفحہ", pagesShort: "صفحات",
    dummyInvoice: "ٹیکس انوائس 2026.pdf", dummyPassport: "پاسپورٹ کاپی.pdf", dummyLease: "آفس لیز.pdf",
    today: "آج، 10:15", yesterday: "کل", printed: "پرنٹ شدہ", bw: "بلیک اینڈ وائٹ",
  },
};

const state = { theme: "light", lang: "en", dir: "ltr", preview: "normal", screen: "home", sheet: null, grid: false, select: false };

const $ = (sel, root = document) => root.querySelector(sel);
const t = (k) => (T[state.lang] && T[state.lang][k]) || T.en[k] || k;

const ICONS = {
  scan: '<path d="M4 8V5a1 1 0 0 1 1-1h3M16 4h3a1 1 0 0 1 1 1v3M20 16v3a1 1 0 0 1-1 1h-3M8 20H5a1 1 0 0 1-1-1v-3"/><path d="M4 12h16"/>',
  folder: '<path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/>',
  print: '<path d="M6 9V3h12v6"/><rect x="4" y="9" width="16" height="8" rx="2"/><path d="M7 17h10v4H7z"/>',
  grid: '<rect x="3" y="3" width="8" height="8" rx="2"/><rect x="13" y="3" width="8" height="8" rx="2"/><rect x="3" y="13" width="8" height="8" rx="2"/><rect x="13" y="13" width="8" height="8" rx="2"/>',
  list: '<path d="M8 6h13M8 12h13M8 18h13"/><circle cx="4" cy="6" r="1"/><circle cx="4" cy="12" r="1"/><circle cx="4" cy="18" r="1"/>',
  search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/>',
  filter: '<path d="M3 5h18l-7 8v6l-4 2v-8z"/>',
  settings: '<circle cx="12" cy="12" r="3"/><path d="M12 2v3M12 19v3M4.2 4.2l2.1 2.1M17.7 17.7l2.1 2.1M2 12h3M19 12h3M4.2 19.8l2.1-2.1M17.7 6.3l2.1-2.1"/>',
  more: '<circle cx="5" cy="12" r="1.6"/><circle cx="12" cy="12" r="1.6"/><circle cx="19" cy="12" r="1.6"/>',
  lock: '<rect x="4" y="10" width="16" height="11" rx="3"/><path d="M8 10V7a4 4 0 0 1 8 0v3"/>',
  back: '<path d="m15 18-6-6 6-6"/>',
  id: '<rect x="3" y="5" width="18" height="14" rx="3"/><circle cx="8.5" cy="11" r="2"/><path d="M5.5 16c.8-1.6 2-2.3 3-2.3s2.2.7 3 2.3M14 10h4M14 14h4"/>',
  import: '<path d="M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z"/><path d="M14 3v6h6"/><path d="M12 12v5m0 0-2-2m2 2 2-2"/>',
  camera: '<path d="M4 8h3l2-3h6l2 3h3a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1z"/><circle cx="12" cy="14" r="3.5"/>',
  doc: '<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v5h5"/>',
  check: '<path d="m5 12 5 5 9-10"/>',
  x: '<path d="M6 6l12 12M18 6 6 18"/>',
  rotate: '<path d="M3 12a9 9 0 1 0 3-6.7"/><path d="M3 4v5h5"/>',
  crop: '<path d="M6 2v14a2 2 0 0 0 2 2h14"/><path d="M2 6h14a2 2 0 0 1 2 2v14"/>',
  pen: '<path d="M4 20l4-1 11-11a2.8 2.8 0 0 0-4-4L4 15z"/><path d="m13.5 5.5 5 5"/>',
  left: '<path d="m14 7-5 5 5 5"/>',
  right: '<path d="m10 7 5 5-5 5"/>',
  trash: '<path d="M4 7h16M9 7V4h6v3M6 7l1 14h10l1-14"/>',
  share: '<circle cx="6" cy="12" r="2.5"/><circle cx="18" cy="6" r="2.5"/><circle cx="18" cy="18" r="2.5"/><path d="m8.2 10.8 7.6-3.6M8.2 13.2l7.6 3.6"/>',
  printer: '<path d="M6 9V3h12v6"/><rect x="4" y="9" width="16" height="8" rx="2"/><path d="M7 17h10v4H7z"/><circle cx="17.5" cy="12" r=".8"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
};

function icon(name, cls = "") {
  return `<svg class="icon ${cls}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${ICONS[name] || ""}</svg>`;
}

const DOCS = [
  { name: "dummyInvoice", pages: 4, size: "1.2 MB", time: "today", tags: ["OCR", "bw"] },
  { name: "dummyPassport", pages: 2, size: "840 KB", time: "yesterday", tags: ["OCR"] },
  { name: "dummyLease", pages: 12, size: "4.8 MB", time: "yesterday", tags: ["printed"] },
];

function pill(label, cls = "") { return `<span class="pill ${cls}">${label}</span>`; }
function docTags(d) {
  return d.tags.map((x) => {
    if (x === "OCR") return pill("OCR", "blue");
    if (x === "bw") return pill(t("bw"));
    if (x === "printed") return pill(t("printed"), "green");
    return pill(x);
  }).join("");
}

function header(title, action) {
  return `<header class="app-header"><h1>${title}</h1>${
    action === "settings"
      ? `<button class="iconbtn" data-go="settings" aria-label="${t("settings")}">${icon("settings")}</button>`
      : ""
  }</header>`;
}

function subheader(title, back = "home") {
  return `<header class="subheader"><button class="iconbtn" data-go="${back}" aria-label="${t("back")}">${icon("back", "mirror")}</button><h1>${title}</h1></header>`;
}

function nav(active) {
  const item = (id, ic, label) =>
    `<button class="navitem ${active === id ? "active" : ""}" data-go="${id}">${icon(ic)}<span>${label}</span></button>`;
  return `<nav class="navbar">
    <button class="fab" data-sheet="scan" aria-label="${t("scanDoc")}">${icon("camera")}</button>
    <div class="navrow">
      ${item("home", "scan", t("home"))}
      ${item("files", "folder", t("files"))}
      <span class="navspacer"></span>
      ${item("tools", "grid", t("tools"))}
      ${item("printers", "print", t("printers"))}
    </div>
  </nav>`;
}

function stateBlock(kind, cta = t("scanDoc"), action = "") {
  if (kind === "loading") {
    return `<div class="skeleton" aria-label="Loading">
      <div class="sk line"></div><div class="sk row"></div><div class="sk row"></div><div class="sk row"></div><div class="sk line short"></div>
    </div>`;
  }
  if (kind === "error") {
    return `<div class="state-block"><div class="state-icon">${icon("x")}</div><h3>${t("errTitle")}</h3><p>${t("errBody")}</p>
      <button class="btn" ${action ? `data-go="${action}"` : `data-sheet="scan"`}>${t("retry")}</button></div>`;
  }
  return `<div class="state-block"><div class="state-icon">${icon("doc")}</div><h3>${t("emptyTitle")}</h3><p>${t("emptyBody")}</p>
    <button class="btn" data-sheet="scan">${cta}</button></div>`;
}
function withStates(normal, cta = t("scanDoc"), action = "") {
  return state.preview === "normal" ? normal : stateBlock(state.preview, cta, action);
}

function docRow(d) {
  return `<div class="card doc-row" data-go="detail">
    <div class="thumb"></div>
    <div class="doc-main"><strong>${t(d.name)}</strong>
      <span class="meta">${d.pages} ${t("pages")} · ${d.size} · ${t(d.time)}</span>
      <div class="doc-tags">${docTags(d)}</div>
    </div>
    <button class="iconbtn" data-sheet="docmenu" aria-label="${t("more")}">${icon("more")}</button>
  </div>`;
}

/* ---------------- Screens ---------------- */

function screenHome() {
  const body = `
    <div class="search-pill" data-go="files">${icon("search")}<span>${t("search")}</span>${icon("filter")}</div>
    <div class="quick-grid">
      <button class="tile primary" data-sheet="scan">${icon("scan")}<span>${t("scanDoc")}</span></button>
      <button class="tile" data-go="idcard">${icon("id")}<span>${t("idCard")}</span></button>
      <button class="tile" data-sheet="import">${icon("import")}<span>${t("importPdf")}</span></button>
      <button class="tile" data-go="print">${icon("print")}<span>${t("quickPrint")}</span></button>
    </div>
    <div class="card strip">
      <span class="dot ok"></span>
      <div class="stack"><strong>HP LaserJet 3390</strong><span class="meta">Wi-Fi · ${t("ready")}</span></div>
      <button class="link" data-go="printers">${t("change")}</button>
    </div>
    <div class="card strip">
      <span class="dot"></span>
      <div class="stack"><strong>${t("scanFromPrinter")}</strong><span class="meta">eSCL · ${t("available")}</span></div>
      <button class="link" data-go="detail">${t("scan")}</button>
    </div>
    <div class="section-head">
      <h2>${t("recent")}</h2>
      <button class="iconbtn" data-grid="1" aria-label="${t("grid")}">${icon(state.grid ? "list" : "grid")}</button>
      <button class="link" data-go="files">${t("viewAll")}</button>
    </div>
    ${withStates(state.grid
      ? `<div class="two-col">${DOCS.map((d) => `<div class="card doc-row" data-go="detail" style="flex-direction:column;align-items:stretch"><div class="thumb grid-thumb"></div><div class="doc-main"><strong>${t(d.name)}</strong><span class="meta">${d.pages} ${t("pages")} · ${d.size}</span></div></div>`).join("")}</div>`
      : DOCS.map(docRow).join(""))}
  `;
  return header(t("appName"), "settings") + `<div class="screen with-nav">${body}</div>` + nav("home");
}

function screenFiles() {
  const body = `
    <div class="search-pill">${icon("search")}<span>${t("search")}</span></div>
    <div class="chips">
      <button class="chip active" data-chip>${t("all")}</button>
      <button class="chip" data-chip>${t("invoices")}</button>
      <button class="chip" data-chip>${t("idCard")}</button>
      <button class="chip" data-chip>${t("work")}</button>
      <button class="chip" data-chip>${t("vault")}</button>
    </div>
    <div class="section-head">
      <h2>${DOCS.length} ${t("files")}</h2>
      <button class="link">${t("sort")}: ${t("date")}</button>
      <button class="iconbtn" data-grid="1" aria-label="${t("list")}">${icon(state.grid ? "list" : "grid")}</button>
      <button class="link" data-select="1">${state.select ? t("cancel") : t("select")}</button>
    </div>
    ${withStates(DOCS.map((d) => state.select
      ? `<div class="card doc-row">${icon("check")}<div class="doc-main"><strong>${t(d.name)}</strong><span class="meta">${d.pages} ${t("pages")} · ${d.size}</span></div></div>`
      : docRow(d)).join(""), t("scanDoc"))}
    ${state.select
      ? `<div class="card strip"><div class="stack"><strong>${t("selected")}: 2</strong></div>
         <div class="actions"><button class="btn ghost" data-sheet="export">${t("export")}</button><button class="btn" data-go="print">${t("print")}</button><button class="btn danger" data-sheet="vault">${t("vault")}</button></div></div>`
      : ""}
  `;
  return header(t("files")) + `<div class="screen with-nav">${body}</div>` + nav("files");
}

function screenDetail() {
  const preview = `<div class="page-preview">
      <div class="pp-title">INVOICE</div>
      <div class="pp-line"></div><div class="pp-line short"></div><div class="pp-line"></div>
      <div class="pp-line tiny"></div><div class="pp-line ink"></div>
      <div class="pp-line"></div><div class="pp-line short"></div><div class="pp-line"></div>
      <div class="pp-line ink" style="margin-inline-start:55%"></div>
    </div>`;
  const film = [1, 2, 3, 4, 5].map((n) => `<button class="filmitem ${n === 2 ? "active" : ""}">${n}</button>`).join("");
  const body = `
    ${withStates(`
      ${preview}
      <div class="pager">${t("page")} 2 ${t("of")} 5</div>
      <div class="filmstrip">${film}</div>
      <div class="toolrow">
        <button class="iconbtn" aria-label="Move earlier">${icon("left", "mirror")}</button>
        <button class="iconbtn" aria-label="Move later">${icon("right", "mirror")}</button>
        <button class="iconbtn" data-sheet="confirmdelete" aria-label="${t("delete")}">${icon("trash")}</button>
        <button class="iconbtn" aria-label="Rotate">${icon("rotate")}</button>
        <button class="iconbtn" aria-label="Crop">${icon("crop")}</button>
        <button class="iconbtn" data-sheet="annotate" aria-label="Sign">${icon("pen")}</button>
      </div>
      <div class="actions">
        <button class="btn" data-go="print">${t("print")}</button>
        <button class="btn ghost" data-sheet="export">${t("export")}</button>
        <button class="btn ghost" data-sheet="ocr">${t("ocr")}</button>
        <button class="btn ghost" data-sheet="info">${t("info")}</button>
      </div>
    `, t("scanDoc"), "files")}
  `;
  return subheader(t("dummyInvoice"), "files") + `<div class="screen">${body}</div>`;
}

function screenTools() {
  const card = (ic, title, body, action) => `<button class="card list-row" ${action}>
      <span class="icon-wrap">${icon(ic)}</span>
      <span class="stack"><strong>${title}</strong><span class="meta">${body}</span></span>
      <span class="chev">›</span>
    </button>`;
  const body = withStates(`
    <div class="list card">
      ${card("folder", t("merge") + " PDFs", "Combine several PDFs into one", 'data-sheet="merge"')}
      ${card("print", t("compress") + " PDF", "Re-encode images to shrink a file", 'data-sheet="compress"')}
      ${card("list", t("history"), "Past print jobs", 'data-go="history"')}
    </div>`, t("merge"));
  return header(t("tools")) + `<div class="screen with-nav">${body}</div>` + nav("tools");
}

function screenPrinters() {
  const printer = (name, meta, selected) => `<div class="card doc-row">
      ${icon("printer")}
      <div class="doc-main"><strong>${name}</strong><span class="meta">${meta}</span></div>
      ${selected ? pill("Default", "blue") : ""}
      <button class="iconbtn" aria-label="${t("more")}">${icon("more")}</button>
    </div>`;
  const body = `
    <div class="card hero">
      <h2>HP LaserJet 3390</h2>
      <span class="meta">Wi-Fi · ${t("ready")}</span>
      <button class="btn" data-go="print">${t("print")}</button>
    </div>
    <div class="section-head"><h2>${t("savedPrinters")}</h2><button class="link" data-sheet="addprinter">${t("addPrinter")}</button></div>
    ${withStates(printer("HP LaserJet 3390", "192.168.10.24 · PCL5e", true) + printer("HP LaserJet M1536", "192.168.100.118 · PostScript", false), t("addPrinter"))}
    <div class="section-head"><h2>${t("foundPrinters")}</h2></div>
    <div class="card strip"><span class="dot ok"></span><div class="stack"><strong>Office-MFP-4</strong><span class="meta">Tap to add</span></div><button class="link" data-sheet="addprinter">${t("addPrinter")}</button></div>
    <div class="card strip">
      <span class="icon-wrap" style="width:34px;height:34px;border-radius:10px;display:grid;place-items:center;background:color-mix(in srgb, var(--primary) 12%, transparent);color:var(--primary)">${icon("print")}</span>
      <div class="stack"><strong>${t("serviceTitle")}</strong><span class="meta">${t("serviceBody")}</span></div>
    </div>
  `;
  return header(t("printers")) + `<div class="screen with-nav">${body}</div>` + nav("printers");
}

function screenPrint() {
  const body = `
    <div class="chips">
      <button class="chip active" data-chip>${t("idCard")}</button>
      <button class="chip" data-chip>${t("files")}</button>
      <button class="chip" data-chip>${t("scanDoc")}</button>
    </div>
    <div class="page-preview"><div class="pp-title">Print preview</div>
      <div class="pp-line"></div><div class="pp-line short"></div><div class="pp-line"></div><div class="pp-line"></div>
      <div class="pp-line tiny"></div><div class="pp-line short"></div></div>
    <div class="filmstrip">${[1, 2, 3].map((n) => `<button class="filmitem ${n === 1 ? "active" : ""}">${n}</button>`).join("")}</div>
    <div class="card strip">
      <span class="dot ok"></span>
      <div class="stack"><strong>HP LaserJet 3390</strong><span class="meta">A4 · 1 ${t("copies")}</span></div>
      <button class="iconbtn" data-sheet="printsettings" aria-label="${t("printSettings")}">${icon("settings")}</button>
      <button class="btn" data-sheet="printjob">${t("print")}</button>
    </div>
  `;
  return subheader(t("print"), "home") + `<div class="screen">${body}</div>`;
}

function screenSettings() {
  const row = (ic, title, trailing = "") => `<button class="list-row" ${title === t("history") ? 'data-go="history"' : ""}>
      <span class="icon-wrap">${icon(ic)}</span><span class="stack"><strong>${title}</strong></span><span class="chev">${trailing || "›"}</span>
    </button>`;
  const body = `
    <div class="chips">
      ${["system", "light", "dark"].map((m) => `<button class="chip ${m === "dark" ? "active" : ""}" data-chip>${t(m)}</button>`).join("")}
    </div>
    ${withStates(`<div class="list card">
      ${row("print", t("updates"))}
      ${row("check", t("pro"))}
      ${row("folder", t("drive"))}
      ${row("lock", t("sync"))}
      ${row("doc", t("support"))}
      ${row("settings", t("appearance"))}
      ${row("doc", t("language"), "English / اردو")}
      ${row("doc", t("history"))}
      ${row("doc", t("diagnostics"))}
      ${row("doc", t("about"), "1.9.0")}
      ${row("doc", t("usage"))}
    </div>`)}
  `;
  return subheader(t("settings"), "home") + `<div class="screen">${body}</div>`;
}

function screenIdCard() {
  const body = `
    <div class="chips">
      ${["Single", "Multi", "Duplex"].map((m, i) => `<button class="chip ${i === 1 ? "active" : ""}" data-chip>${m}</button>`).join("")}
    </div>
    <div class="page-preview" style="aspect-ratio:1/1.2">
      <div class="pp-title">ID CARD · A4</div>
      <div class="two-col" style="gap:8px">
        ${[1, 2, 3, 4].map(() => `<div style="aspect-ratio:1.58;border:1px dashed #94a3b8;border-radius:8px;padding:6px;font-size:8px;display:flex;gap:6px;align-items:center"><span style="width:22px;height:26px;border-radius:4px;background:#e2e8f0;display:inline-block"></span><span>NAME<br>ID 12345-6789012-3</span></div>`).join("")}
      </div>
    </div>
    <div class="chips">
      ${["Original", "Clean", "Gray", "B&W", "AI 4×"].map((m, i) => `<button class="chip ${i === 1 ? "active" : ""}" data-chip>${m}</button>`).join("")}
    </div>
    <div class="actions">
      <button class="btn" data-go="print">${t("print")}</button>
      <button class="btn ghost">${t("save")}</button>
    </div>
  `;
  return subheader(t("idCard"), "home") + `<div class="screen">${withStates(body, t("idCard"))}</div>`;
}

function screenHistory() {
  const job = (name, ok, time) => `<div class="card doc-row">
      <div class="doc-main"><strong>${name}</strong><span class="meta">HP LaserJet 3390 · ${time}</span></div>
      ${ok ? pill("Sent", "green") : pill("Failed", "amber")}
    </div>`;
  const body = withStates(job("Tax Invoice 2026.pdf", true, "10:16") + job("Passport Copy.pdf", false, "09:02") + job("Office Lease.pdf", true, "Yesterday"), t("scanDoc"));
  return subheader(t("history"), "tools") + `<div class="screen">${body}</div>`;
}

function screenOnboarding() {
  const body = `
    <div class="card" style="padding:20px;text-align:center">
      <div style="width:64px;height:64px;border-radius:50%;margin:0 auto 12px;display:grid;place-items:center;background:color-mix(in srgb, var(--primary) 14%, transparent);color:var(--primary)">${icon("scan")}</div>
      <h2 style="margin:0 0 6px;font-size:20px">${t("onboardingTitle")}</h2>
      <p class="muted" style="margin:0">${t("onboardingBody")}</p>
    </div>
    <div class="card" style="padding:16px;display:flex;flex-direction:column;gap:12px">
      <div style="display:flex;gap:12px;align-items:flex-start"><span class="pill blue">1</span><span>${t("step1")}</span></div>
      <div style="display:flex;gap:12px;align-items:flex-start"><span class="pill blue">2</span><span>${t("step2")}</span></div>
      <div style="display:flex;gap:12px;align-items:flex-start"><span class="pill blue">3</span><span>${t("step3")}</span></div>
    </div>
    <div class="card" style="padding:16px;display:flex;flex-direction:column;gap:10px">
      <strong>${t("usage")}</strong>
      <span class="meta">${t("errBody")}</span>
      <div class="actions">
        <button class="btn ghost" data-go="home">${t("deny")}</button>
        <button class="btn" data-go="home">${t("allow")}</button>
      </div>
    </div>
  `;
  return `<div class="screen">${withStates(body)}</div>`;
}

const SCREENS = {
  home: screenHome, files: screenFiles, detail: screenDetail, tools: screenTools, printers: screenPrinters,
  print: screenPrint, settings: screenSettings, idcard: screenIdCard, history: screenHistory, onboarding: screenOnboarding,
};

/* ---------------- Sheets ---------------- */

const SHEETS = {
  scan: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("scanDoc")}</h2>
    <p class="muted" style="margin-top:0">ML Kit document scanner · auto crop · multi-page</p>
    <div class="list card" style="margin-top:10px">
      <button class="list-row" data-close>${icon("camera")}<span class="stack"><strong>Scan with camera</strong></span><span class="chev">›</span></button>
      <button class="list-row" data-go="idcard">${icon("id")}<span class="stack"><strong>${t("idCard")}</strong></span><span class="chev">›</span></button>
      <button class="list-row" data-close>${icon("import")}<span class="stack"><strong>${t("importPdf")}</strong></span><span class="chev">›</span></button>
    </div>
    <button class="btn ghost" style="margin-top:12px;width:100%;justify-content:center" data-close>${t("cancel")}</button>
  </div>`,
  import: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("importPdf")}</h2>
    <div class="list card">
      <button class="list-row" data-close>${icon("doc")}<span class="stack"><strong>Tax Invoice 2026.pdf</strong><span class="meta">1.2 MB</span></span></button>
      <button class="list-row" data-close>${icon("doc")}<span class="stack"><strong>Office Lease.pdf</strong><span class="meta">4.8 MB</span></span></button>
    </div>
  </div>`,
  docmenu: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <div class="list card">
      <button class="list-row" data-go="detail">${icon("doc")}<span class="stack"><strong>${t("open")}</strong></span></button>
      <button class="list-row" data-go="print">${icon("print")}<span class="stack"><strong>${t("print")}</strong></span></button>
      <button class="list-row" data-close>${icon("share")}<span class="stack"><strong>${t("share")}</strong></span></button>
      <button class="list-row" data-close>${icon("pen")}<span class="stack"><strong>${t("rename")}</strong></span></button>
      <button class="list-row" data-sheet="vault">${icon("lock")}<span class="stack"><strong>${t("vault")}</strong></span></button>
    </div>
  </div>`,
  export: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("export")}</h2>
    <div class="list card">
      ${["PDF", "JPG", "ZIP", t("pdfA"), t("compress"), t("password")].map((x) => `<button class="list-row" data-close>${icon("doc")}<span class="stack"><strong>${x}</strong></span></button>`).join("")}
    </div>
  </div>`,
  ocr: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("ocr")}</h2>
    <div class="chips">${["English", "اردو", "عربی", "ہندی", "بنگالی"].map((x, i) => `<button class="chip ${i === 0 ? "active" : ""}" data-chip>${x}</button>`).join("")}</div>
    <div class="progress" style="margin:12px 0"><i style="inline-size:68%"></i></div>
    <div class="card" style="padding:12px;font-size:13px;line-height:1.6;max-height:150px;overflow:auto">
      INVOICE 2026<br>Date: 12/03/2024<br>Total: Rs 1,250.50<br>Contact: ali.khan@example.com<br>+92 300 1234567
    </div>
    <div class="actions" style="margin-top:12px">
      <button class="btn ghost" data-close>${t("copy")}</button>
      <button class="btn ghost" data-close>${t("export")} .txt</button>
      <button class="btn" data-close>Searchable PDF</button>
    </div>
  </div>`,
  info: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("info")}</h2>
    <div class="kv"><span>Date</span><b>12/03/2024</b></div>
    <div class="kv"><span>Amount</span><b>Rs 1,250.50</b></div>
    <div class="kv"><span>Email</span><b>ali.khan@example.com</b></div>
    <div class="kv"><span>Phone</span><b>+92 300 1234567</b></div>
    <div class="kv"><span>Link</span><b>example.com/docs</b></div>
    <div class="sheet-actions"><button class="btn ghost" data-close>${t("close")}</button><button class="btn" data-close>${t("copy")}</button></div>
  </div>`,
  printsettings: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("printSettings")}</h2>
    <div class="kv"><span>${t("copies")}</span><b>1</b></div>
    <div class="kv"><span>${t("paper")}</span><b>A4</b></div>
    <div class="kv"><span>${t("duplex")}</span><b>Off</b></div>
    <div class="kv"><span>${t("quality")}</span><b>Auto</b></div>
    <div class="kv"><span>${t("scale")}</span><b>Fit</b></div>
    <div class="kv"><span>${t("nup")}</span><b>1</b></div>
    <div class="kv"><span>${t("color")}</span><b>B&W</b></div>
    <div class="sheet-actions"><button class="btn" data-close>${t("save")}</button></div>
  </div>`,
  printjob: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("job")}</h2>
    <p class="muted" style="margin-top:0">HP LaserJet 3390</p>
    <div class="progress"><i style="inline-size:62%"></i></div>
    <p class="meta">${t("printing")} 62% · ${t("page")} 2 ${t("of")} 3</p>
    <div class="actions"><button class="btn ghost" data-close>${t("cancel")}</button><button class="btn ghost" data-close>${t("cancelOnPrinter")}</button></div>
  </div>`,
  annotate: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>Sign & annotate</h2>
    <div class="chips">${["Select", "Pen", "Highlighter", "Text", "Redact"].map((x, i) => `<button class="chip ${i === 0 ? "active" : ""}" data-chip>${x}</button>`).join("")}</div>
    <div class="card" style="height:120px;margin:12px 0;display:grid;place-items:center;background:#fff;color:#0f172a;font-family:Georgia,serif;font-size:26px;font-style:italic">Signature</div>
    <div class="actions"><button class="btn ghost" data-close>New signature</button><button class="btn ghost" data-close>Clear</button><button class="btn" data-close>Save</button></div>
  </div>`,
  vault: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("vaultTitle")}</h2>
    <p class="muted" style="margin-top:0">${t("confirmLock")}</p>
    <div class="list card">
      <div class="list-row">${icon("lock")}<span class="stack"><strong>Passport Copy.pdf</strong><span class="meta">840 KB · yesterday</span></span><button class="link">${t("restore")}</button></div>
      <div class="list-row">${icon("lock")}<span class="stack"><strong>Bank Statement.pdf</strong><span class="meta">2.1 MB · 12 Dec</span></span><button class="link">${t("restore")}</button></div>
    </div>
    <div class="sheet-actions"><button class="btn" data-close>${t("unlock")}</button></div>
  </div>`,
  merge: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("merge")} PDFs</h2>
    <div class="list card">
      <div class="list-row">${icon("doc")}<span class="stack"><strong>Tax Invoice 2026.pdf</strong></span></div>
      <div class="list-row">${icon("doc")}<span class="stack"><strong>Office Lease.pdf</strong></span></div>
    </div>
    <div class="sheet-actions"><button class="btn" data-close>${t("merge")}</button></div>
  </div>`,
  compress: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("compress")} PDF</h2>
    <p class="muted" style="margin-top:0">4.8 MB → ~1.6 MB (estimated)</p>
    <div class="progress"><i style="inline-size:35%"></i></div>
    <div class="sheet-actions"><button class="btn" data-close>${t("compress")}</button></div>
  </div>`,
  addprinter: () => `<div class="scrim" data-close></div><div class="sheet"><div class="grabber"></div>
    <h2>${t("addPrinter")}</h2>
    <div class="chips">${["Wi-Fi", "IP", "Wi-Fi Direct", "USB", "Bluetooth"].map((x, i) => `<button class="chip ${i === 0 ? "active" : ""}" data-chip>${x}</button>`).join("")}</div>
    <div class="card" style="padding:14px;margin-top:12px"><span class="meta">IP / hostname</span><div style="font-size:18px;font-weight:600">192.168.10.24</div></div>
    <div class="sheet-actions"><button class="btn ghost" data-close>${t("cancel")}</button><button class="btn" data-close>${t("save")}</button></div>
  </div>`,
  confirmdelete: () => `<div class="scrim" data-close></div><div class="dialog">
    <h2>${t("delete")}?</h2><p class="muted">Page 2 will be removed from the document.</p>
    <div class="sheet-actions"><button class="btn ghost" data-close>${t("cancel")}</button><button class="btn danger" data-close>${t("delete")}</button></div>
  </div>`,
};

/* ---------------- Render & events ---------------- */

function syncSegs() {
  document.querySelectorAll(".seg").forEach((b) => {
    const key = b.dataset.theme ? "theme" : b.dataset.lang ? "lang" : b.dataset.dir ? "dir" : "preview";
    const value = b.dataset.theme || b.dataset.lang || b.dataset.dir || b.dataset.state;
    b.classList.toggle("active", state[key] === value);
  });
}

function render() {
  document.documentElement.dataset.theme = state.theme;
  document.documentElement.dataset.lang = state.lang;
  document.documentElement.dir = state.dir;
  document.documentElement.lang = state.lang;
  const screen = SCREENS[state.screen] || SCREENS.home;
  document.getElementById("app").innerHTML = screen();
  document.getElementById("sheet").innerHTML = state.sheet && SHEETS[state.sheet] ? SHEETS[state.sheet]() : "";
  syncSegs();
}

function go(screen) {
  state.screen = screen;
  state.sheet = null;
  if (location.hash !== "#" + screen) location.hash = screen;
  render();
}
function openSheet(name) { state.sheet = name; render(); }
function closeSheet() { state.sheet = null; render(); }

document.addEventListener("click", (e) => {
  const target = e.target.closest("[data-go],[data-sheet],[data-close],[data-theme],[data-lang],[data-dir],[data-state],[data-grid],[data-select],[data-chip]");
  if (!target) return;
  if (target.dataset.theme) state.theme = target.dataset.theme;
  else if (target.dataset.lang) { state.lang = target.dataset.lang; state.dir = target.dataset.lang === "ur" ? "rtl" : "ltr"; }
  else if (target.dataset.dir) state.dir = target.dataset.dir;
  else if (target.dataset.state) state.preview = target.dataset.state;
  else if (target.dataset.go) return go(target.dataset.go);
  else if (target.dataset.sheet) return openSheet(target.dataset.sheet);
  else if (target.hasAttribute("data-close")) return closeSheet();
  else if (target.dataset.grid) state.grid = !state.grid;
  else if (target.dataset.select) state.select = !state.select;
  else if (target.dataset.chip !== undefined) {
    const group = target.parentElement;
    group.querySelectorAll("[data-chip]").forEach((c) => c.classList.remove("active"));
    target.classList.add("active");
    return;
  }
  render();
});

const [initialScreen, initialQuery] = location.hash.slice(1).split("?");
if (SCREENS[initialScreen]) state.screen = initialScreen;
new URLSearchParams(initialQuery || "").forEach((value, key) => {
  if (key === "theme" && ["light", "dark"].includes(value)) state.theme = value;
  if (key === "lang" && ["en", "ur"].includes(value)) state.lang = value;
  if (key === "dir" && ["ltr", "rtl"].includes(value)) state.dir = value;
  if (key === "state" && ["normal", "empty", "loading", "error"].includes(value)) state.preview = value;
});
window.addEventListener("hashchange", () => {
  const s = location.hash.slice(1).split("?")[0];
  if (SCREENS[s] && s !== state.screen) { state.screen = s; state.sheet = null; render(); }
});
render();
