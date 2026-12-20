/**
 * Client-side decryption for a PrintScan Pro sync folder (WebCrypto only, no network).
 *
 * Format, matching the Android app (SyncCrypto/SyncEngine/VaultFormat):
 *  - psync.salt: 16 random bytes
 *  - psync.key / psync.recovery: 12-byte IV + AES-GCM(master key)
 *  - *.psenc: "PSV1" + 12-byte IV + AES-GCM(4-byte big-endian name length + UTF-8 name + file bytes)
 * The passphrase-derived key is PBKDF2-HMAC-SHA256, 310000 iterations, 256 bits.
 */
const MAGIC = new Uint8Array([0x50, 0x53, 0x56, 0x31]); // "PSV1"
const IV_BYTES = 12;
const TAG_BITS = 128;
const PBKDF2_ITERATIONS = 310000;

/** Derives the key-encryption key from a passphrase or recovery key. */
export async function deriveKek(secret, salt) {
  const base = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), "PBKDF2", false, ["deriveKey"]);
  return crypto.subtle.deriveKey(
    { name: "PBKDF2", salt, iterations: PBKDF2_ITERATIONS, hash: "SHA-256" },
    base,
    { name: "AES-GCM", length: 256 },
    false,
    ["decrypt"],
  );
}

/** Unwraps the master key with a passphrase or recovery key. */
export async function unwrapMasterKey(wrapped, secret, salt) {
  const bytes = new Uint8Array(wrapped);
  if (bytes.length <= IV_BYTES) throw new Error("Wrapped key is truncated");
  const kek = await deriveKek(secret, salt);
  const raw = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv: bytes.slice(0, IV_BYTES), tagLength: TAG_BITS },
    kek,
    bytes.slice(IV_BYTES),
  );
  return crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["decrypt"]);
}

/** Decrypts one .psenc file into { name, content }. Throws if it was tampered with. */
export async function decryptSyncFile(masterKey, fileBytes) {
  const data = new Uint8Array(fileBytes);
  if (data.length < MAGIC.length + IV_BYTES + 16) throw new Error("File is too short");
  for (let i = 0; i < MAGIC.length; i++) {
    if (data[i] !== MAGIC[i]) throw new Error("Not a PrintScan sync file");
  }
  const iv = data.slice(MAGIC.length, MAGIC.length + IV_BYTES);
  const ciphertext = data.slice(MAGIC.length + IV_BYTES);
  const plain = new Uint8Array(
    await crypto.subtle.decrypt({ name: "AES-GCM", iv, tagLength: TAG_BITS }, masterKey, ciphertext),
  );
  if (plain.length < 4) throw new Error("Missing name header");
  const nameLength = new DataView(plain.buffer, plain.byteOffset, plain.byteLength).getInt32(0);
  if (nameLength < 1 || nameLength > 1024 || 4 + nameLength > plain.length) throw new Error("Bad name header");
  return {
    name: new TextDecoder().decode(plain.slice(4, 4 + nameLength)),
    content: plain.slice(4 + nameLength),
  };
}
