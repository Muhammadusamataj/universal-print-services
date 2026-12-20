import { unwrapMasterKey, decryptSyncFile } from "./sync-crypto.js";

const $ = (id) => document.getElementById(id);
const folderInput = $("folder");
const drop = $("drop");
const fileStatus = $("file-status");
const passSection = $("step-pass");
const docsSection = $("step-docs");
const passphrase = $("passphrase");
const useRecovery = $("use-recovery");
const unlockBtn = $("unlock");
const errorEl = $("error");
const docsList = $("docs");
const docCount = $("doc-count");
const preview = $("preview");
const lockBtn = $("lock");

let files = new Map(); // basename -> File
let masterKey = null;
let docs = [];
let objectUrls = [];

function setFiles(fileList) {
  files = new Map();
  for (const f of fileList) files.set(f.name, f);
  const scans = [...files.keys()].filter((n) => n.endsWith(".psenc")).length;
  fileStatus.textContent = files.has("psync.salt")
    ? `${scans} encrypted scan(s) found`
    : "psync.salt not found - choose the whole sync folder";
  passSection.hidden = !files.has("psync.salt");
  errorEl.textContent = "";
}

folderInput.addEventListener("change", () => setFiles(folderInput.files));
drop.addEventListener("dragover", (e) => { e.preventDefault(); drop.classList.add("over"); });
drop.addEventListener("dragleave", () => drop.classList.remove("over"));
drop.addEventListener("drop", (e) => {
  e.preventDefault();
  drop.classList.remove("over");
  setFiles(e.dataTransfer.files);
});

async function read(name) {
  const f = files.get(name);
  return f ? new Uint8Array(await f.arrayBuffer()) : null;
}

unlockBtn.addEventListener("click", async () => {
  errorEl.textContent = "";
  unlockBtn.disabled = true;
  try {
    const salt = await read("psync.salt");
    const wrapped = await read(useRecovery.checked ? "psync.recovery" : "psync.key");
    if (!salt || !wrapped) throw new Error("sync files are missing");
    if (!passphrase.value) throw new Error("enter the passphrase or recovery key");
    masterKey = await unwrapMasterKey(wrapped, passphrase.value, salt);
    passphrase.value = "";
    await loadDocs();
    docsSection.hidden = false;
  } catch (e) {
    errorEl.textContent = "Could not unlock: " + (e?.message || e);
  } finally {
    unlockBtn.disabled = false;
  }
});

async function loadDocs() {
  docs = [];
  for (const [name, file] of files) {
    if (!name.endsWith(".psenc")) continue;
    try {
      const { name: original, content } = await decryptSyncFile(masterKey, new Uint8Array(await file.arrayBuffer()));
      docs.push({ original, content });
    } catch (e) {
      console.warn("Skipping", name, e);
    }
  }
  docs.sort((a, b) => a.original.localeCompare(b.original));
  docCount.textContent = `${docs.length} document(s)`;
  render();
}

function render() {
  docsList.innerHTML = "";
  for (const doc of docs) {
    const li = document.createElement("li");
    const name = document.createElement("span");
    name.className = "name";
    name.textContent = doc.original;
    name.dir = "auto";
    const size = document.createElement("span");
    size.className = "size";
    size.textContent = formatSize(doc.content.length);
    li.append(name, size, action("View", () => showPreview(doc)), action("Download", () => download(doc)));
    docsList.appendChild(li);
  }
}

function action(label, onClick) {
  const b = document.createElement("button");
  b.textContent = label;
  b.addEventListener("click", onClick);
  return b;
}

function formatSize(n) {
  return n >= 1048576 ? (n / 1048576).toFixed(1) + " MB" : Math.max(1, Math.round(n / 1024)) + " KB";
}

function download(doc) {
  const url = blobUrl(doc);
  const a = document.createElement("a");
  a.href = url;
  a.download = doc.original;
  a.click();
}

function blobUrl(doc) {
  const isPdf = doc.original.toLowerCase().endsWith(".pdf");
  const url = URL.createObjectURL(new Blob([doc.content], { type: isPdf ? "application/pdf" : "application/octet-stream" }));
  objectUrls.push(url);
  return url;
}

function showPreview(doc) {
  preview.hidden = false;
  preview.innerHTML = "";
  const isPdf = doc.original.toLowerCase().endsWith(".pdf");
  const isImage = /\.(png|jpe?g|webp)$/i.test(doc.original);
  if (!isPdf && !isImage) {
    preview.textContent = "Preview is not available for this file.";
    return;
  }
  const url = URL.createObjectURL(new Blob([doc.content], { type: isPdf ? "application/pdf" : "image/*" }));
  objectUrls.push(url);
  const el = document.createElement(isPdf ? "iframe" : "img");
  el.src = url;
  el.title = doc.original;
  preview.appendChild(el);
}

lockBtn.addEventListener("click", () => {
  masterKey = null;
  docs = [];
  objectUrls.forEach((u) => URL.revokeObjectURL(u));
  objectUrls = [];
  docsList.innerHTML = "";
  preview.hidden = true;
  preview.innerHTML = "";
  docsSection.hidden = true;
});
