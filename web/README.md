# PrintScan Pro sync viewer (web companion)

A static, client-side web page that opens an encrypted sync folder (the one made by
Settings → Encrypted sync in the Android app), decrypts it in the browser with WebCrypto,
and lets you view or download the scans.

- No server, no account: files are read locally with the file picker.
- Nothing is uploaded; the passphrase and decrypted bytes stay in the tab.
- Same format as the app: PBKDF2-HMAC-SHA256 (310,000 iterations) → AES-GCM key wrap →
  AES-GCM file payload (`PSV1` + IV + ciphertext, with the original name inside).

## Use it

Open `index.html` through any static host, for example:

```sh
python -m http.server 8080 --directory web
# then open http://localhost:8080
```

or publish the `web/` folder with GitHub Pages. (WebCrypto needs a secure context;
`localhost` and `https://` both work.)

Choose the sync folder (or drop its files), enter the passphrase - or tick "Use recovery
key" and paste the recovery key - and unlock. You can view or download each scan.

## Test

The crypto module has a Node test (Node 18+):

```sh
node web/sync-crypto.test.mjs
# sync-crypto: OK (roundtrip, wrong passphrase rejected, tamper rejected)
```

The test builds the same wrapped key and encrypted file format with WebCrypto and checks
that the viewer's code decrypts them, rejects a wrong passphrase and rejects tampering.
