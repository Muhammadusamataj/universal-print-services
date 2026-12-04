# NokoPrint 5.28.8 — read-only interoperability findings

Method: unzip + manifest decode (androguard) + string-table inspection of the `classes*.dex` files. **No decompilation of logic, no code, assets or driver data were copied.** The APK supplied is only the *base* split: `requiredSplitTypes="base__abi,base__density"`, and it contains **no `lib/` directory**, so native libraries could not be inspected.

## Verified
| Item | Finding |
|---|---|
| Package / version | `com.nokoprint` 5.28.8 (52808), minSdk 32, targetSdk 36 |
| PrintService | **Confirmed**: `com.nokoprint.core.NativePrintService`, `android:permission="android.permission.BIND_PRINT_SERVICE"`, `exported=true`, action `android.printservice.PrintService`, metadata `res/xml/printservice_meta.xml` |
| Print service metadata | `<print-service android:addPrintersActivity="com.nokoprint.ActivityDevices" android:vendor=…/>` (same pattern we use) |
| Other print entry points | `ActivityPrintDocs`, `ActivityPrintPhotos`, `ActivityPrintWeb`, `ActivityPrintNative`, `ActivityDrivers`, `ActivityUSB` (with `usb_device_filter.xml`) |
| Permissions relevant to printing | INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE (mDNS), BLUETOOTH*/BLUETOOTH_SCAN/CONNECT, ACCESS_FINE_LOCATION, FOREGROUND_SERVICE(_DATA_SYNC), POST_NOTIFICATIONS |
| Ads/tracking | Ad SDK components in manifest/assets (AppLovin, Unity Ads, Vungle, Chartboost, AppBrain, IronSource, Facebook Audience Network, Bigo, Mbridge, Tappx, BidMachine, Firebase/GA, AD_ID permissions). This is what we deliberately omit. |

## Architecture clues (string level, medium confidence)
- Java packages (obfuscated class names, so only grouping is reliable): `discovery` (15 classes), `mdns` (9), `snmp` (19), `ipp` (7), `bjnp` (11, Canon BJNP), `bt` (2), `smb` (86, SMB file access), `core` (45; includes `DocsRender`, `PdfRender`, `DrvWrapper`).
- DNS-SD service types present: `_ipp._tcp`, `_ipps`, `_printer._tcp` (LPD), `_pdl-datastream._tcp` (raw 9100), `_canon-bjnp1._tcp`, `_pdl-datastream._bluetooth`.
- Driver wrappers named in strings: `DrvWrapper_hplip` (`drv_hplip|3.25.6|libdrvhplipJNI.so`), `DrvWrapper_splix` (`drv_splix|2.0.0s|libdrvsplixJNI.so`), `DrvWrapper_escpr` (`drv_escpr|1.8.5|libdrvescprJNI.so`), `DrvWrapper_gutenprint`; strings for ghostscript, CUPS, foomatic, and a large built-in PPD-name→capability table (`hp-deskjet_5570_series.ppd`, Epson/Canon/Lexmark/Samsung entries).
- Error strings: "Can't add printer. LPD error", "Bad SNMP message: bad community name".

## What this tells us (inference, not proof)
1. NokoPrint is, to a large degree, **a packaging of existing open-source driver stacks** (HPLIP, SpliX, Epson ESC/P-R, Gutenprint, Ghostscript, CUPS filters) behind its own discovery and UI. That is why it can print to many legacy devices. This is the strongest "better architecture" lead: the same upstream projects are available to us under their own licences (see `licensing.md`).
2. It speaks LPD and (via `_pdl-datastream`) raw sockets, which matches why it works on your LaserJet 3390 while IPP-only plugins do not.
3. We cannot tell from the base APK which driver/language it picks for the 3390.

## Not verified
- Which language/transport NokoPrint uses for the 3390 (needs the ABI split or a packet capture on your LAN — a capture of port 9100/515 traffic from NokoPrint would settle it).
- Why its *system* print path fails on your setup (no evidence in static strings).
