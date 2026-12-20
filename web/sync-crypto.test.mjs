// Node test for the browser crypto module: node web/sync-crypto.test.mjs
import assert from "node:assert/strict";

const { unwrapMasterKey, decryptSyncFile } = await import("./sync-crypto.js");

const enc = new TextEncoder();
const concat = (...parts) => {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) {
    out.set(p, at);
    at += p.length;
  }
  return out;
};

const salt = crypto.getRandomValues(new Uint8Array(16));
const passphrase = "correct horse battery staple";
const masterRaw = crypto.getRandomValues(new Uint8Array(32));
const masterKey = await crypto.subtle.importKey("raw", masterRaw, "AES-GCM", false, ["encrypt", "decrypt"]);

// Same wrapped-key file the Android app writes (IV + AES-GCM of the master key).
const base = await crypto.subtle.importKey("raw", enc.encode(passphrase), "PBKDF2", false, ["deriveKey"]);
const kek = await crypto.subtle.deriveKey(
  { name: "PBKDF2", salt, iterations: 310000, hash: "SHA-256" },
  base,
  { name: "AES-GCM", length: 256 },
  false,
  ["encrypt"],
);
const wrapIv = crypto.getRandomValues(new Uint8Array(12));
const wrapped = concat(wrapIv, new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv: wrapIv }, kek, masterRaw)));

// One encrypted scan: "PSV1" + IV + AES-GCM(name header + bytes).
const name = enc.encode("Test Scan.pdf");
const content = new Uint8Array([0x25, 0x50, 0x44, 0x46, 1, 2, 3]);
const header = new Uint8Array(4 + name.length);
new DataView(header.buffer).setInt32(0, name.length);
header.set(name, 4);
const iv = crypto.getRandomValues(new Uint8Array(12));
const ciphertext = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, masterKey, concat(header, content)));
const remote = concat(new Uint8Array([0x50, 0x53, 0x56, 0x31]), iv, ciphertext);

const unlocked = await unwrapMasterKey(wrapped, passphrase, salt);
const { name: gotName, content: gotContent } = await decryptSyncFile(unlocked, remote);
assert.equal(gotName, "Test Scan.pdf");
assert.deepEqual(Array.from(gotContent), Array.from(content));

await assert.rejects(unwrapMasterKey(wrapped, "wrong passphrase", salt), "wrong passphrase must be rejected");
const tampered = remote.slice();
tampered[tampered.length - 1] ^= 0xff;
await assert.rejects(decryptSyncFile(unlocked, tampered), "tampered file must be rejected");

console.log("sync-crypto: OK (roundtrip, wrong passphrase rejected, tamper rejected)");
