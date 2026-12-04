# Adding a printer model

1. **Collect evidence**: from the printer's config page / `PJL INFO ID` string (app → Add printer → Test connection), confirm the languages it accepts (PCL5, PCL6, PS) and open ports (9100 / 515).
2. **Add a profile** in `core/.../DriverProfile.kt`: a `DriverProfile` with `modelRegex` matching the PJL model string, `languages` in preference order, `insetPx300` (unprintable edge, multiple of 8), `usePjl`, `supportsDuplex`, `papers`. Leave `status = PROTOCOL_COMPATIBLE_UNTESTED`.
3. Register it in `DriverProfiles.all` (first match wins; keep generic ones last).
4. **Add a test** in `core/src/test` that encodes a synthetic page with the profile and validates the stream (copy `pclStreamIsStructurallyValidAndLossless`).
5. **Physical test**: print the 3-page test PDF from the app; record date, firmware, result and any margin offset in `compatibility-matrix.md`. Only then change status to `FULLY_TESTED`.
6. A new *language* (e.g. PCL XL, PWG raster) = a new encoder class + a `PageLanguage` entry + engine `when` branch; the transports, discovery and PrintService need no change.
