# HP LaserJet 3390 — sirf Android phone se test

APK `UniversalPrint-debug.apk` install karein. Android agar kahe to is file ke liye "Install unknown apps" allow karein. App Android 8.0 (API 26) ya us se naya version mangti hai. Is debug build ka signing key development key hai; future release signing se pehle migration plan chahiye.

1. Phone aur printer ko aik hi reachable Wi-Fi/LAN par rakhein. Printer wired Ethernet par bhi ho sakta hai. Guest-network/client isolation printer connection rok sakti hai.
2. App kholein → **Add by IP**. IP `192.168.10.24` sirf pichla address tha: printer ka current IP likhein. Yeh permanently hardcoded nahin hai.
3. **Test connection / detect driver** chalayen. Port open hona printing success nahin hai. PJL model milne par HP3390 profile suggest hogi; warna manually **HP LaserJet 3390/3392** select karein.
4. Pehla test **RAW** ya **RAW then LPD**, RAW port `9100`, PCL5 language, A4 aur 1 copy se karein. **Save printer** dabayein.
5. Home par printer ke **Print…** mein jayein → **Use built-in 2-page test** → **Print**. File choose karna, PC, internet ya sample download zaroori nahin.
6. Do numbered monochrome pages, text, poora border aur gray ramp check karein. Ruler fit-to-margin rendering ki wajah se exact 100% measurement ka dawa nahin karta. Position aur scale ka asal hardware calibration abhi pending hai.
7. Agar result **Delivery uncertain** ho, dobara foran Print na dabayein. Pehle tray/printer queue check karein: kuch ya tamam pages pehle se print ho sakte hain. Cancel bhi received pages wapas nahin leta.
8. Agar RAW connect se pehle fail ho to RAW then LPD mode LPD azma sakta hai. Printer ke configuration se correct LPD queue confirm karein (`raw` default hai, har firmware ke liye verified nahin). Custom ports/queue entry available hai.
9. PCL data submit hone ke bawajood output ghalat ho to pehle existing job/queue clear aur inspect karein. Us ke baad alag manually selected **POSTSCRIPT_RASTER** job azmayein. App successful/uncertain PCL job ko automatically PS mein resend nahin karegi. Printer configuration ko badalne ke liye default instruction nahin hai.

## Android native Print menu

Home → **Enable Android Print Service** → Universal Print enable karein. Phir PDF viewer/Chrome ka **Print** menu kholein; configured printer select karein. Save/remove kiye huay printers service discovery mein update hote hain. Service enable kiye baghair Android menu mein printer dikhna expected nahin.

## Test feedback mein yeh batayein

Phone model/Android version, printer ka current IP (agar share karna chahein), selected driver/language/transport, app ka exact status, pages ki count/order, border/text quality, aur kya cancel ke baad pages niklay. Personal documents ki jagah built-in diagnostic pages use karna asaan hai. Printer firmware/configuration details mil jayein to compatibility record behtar hoga.

**Submitted/Sent ko physical success na samjhein. HP3390 profile abhi physical-test pending hai.**
