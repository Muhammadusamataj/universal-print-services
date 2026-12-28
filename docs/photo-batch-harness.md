# Real-photo batch harness (1.9.5)

`DocumentCleaner` is covered by 160 synthetic document photos in `core/src/test/.../DocumentCleanerTest.kt`.
Real phone photos have JPEG artefacts, flash glare, mixed lighting, shadows, receipts, handwriting and
coloured stamps that synthetic pixels do not fully reproduce. This harness runs the **exact production
cleaner** on a folder of real photos and produces reviewable metrics and before/after images.

Nothing is uploaded; the cleaner is pure Kotlin and runs locally on the JVM.

## Run

1. Put real document photos in `samples/photos/` (JPG/JPEG/PNG, nested folders are fine), or point at any folder/file.
2. Run:

```powershell
# Windows — default output: core/build/photo-batch/
.\gradlew.bat :core:photoBatch "-PphotoBatchInput=C:\photos\documents"

# with an explicit output folder
.\gradlew.bat :core:photoBatch "-PphotoBatchInput=C:\photos\documents" "-PphotoBatchOut=J:\Temp\opencode\photo-batch"

# one photo at a time is also accepted
.\gradlew.bat :core:photoBatch "-PphotoBatchInput=C:\photos\receipt.jpg"
```

```sh
# macOS / Linux
./gradlew :core:photoBatch -PphotoBatchInput=/path/to/photos -PphotoBatchOut=/tmp/photo-batch
```

The folder must contain at least one JPG/PNG; an empty/missing folder fails with a clear message.
Unreadable files are listed as `error` rows and make the task exit non-zero after all other files finish.

## Output

In the output folder:

| File | Purpose |
|---|---|
| `photo-batch-index.html` | Side-by-side before / after review page (open in any browser) |
| `photo-batch-report.md` | Summary + metrics table for notes/PRs |
| `photo-batch-report.csv` | One row per photo, all metrics, suitable for spreadsheets |
| `NNN-<name>-clean.png` | Lossless PNG of each cleaned document (only when the cleaner treated it as a document) |

Original photos are never modified or copied.

## Metrics

| Metric | Meaning | Good sign for a document |
|---|---|---|
| `White %` | Pixels that are exact RGB 255/255/255 | Rises sharply after cleaning; >= 60% |
| `Ink dark %` | Mean darkness of ink candidates (pixels >22% darker than the nearby paper maximum) | After > before means text got stronger |
| `Ink kept %` | Ink candidates that are not erased to paper white after cleaning | >= 90% |
| `Vivid kept %` | Strongly saturated pixels (sat > 80) whose colour is unchanged | >= 95% — stamps/signatures/printed colours stay coloured |
| `Paper lifted %` | Dim, low-saturation pixels (lum 45..230) that became pure white | Higher = more shadows/tint removed |
| `Mean lum` | Average luminance before -> after | Usually increases for dim paper photos |
| `Status` | `ok`, `review`, `colour-photo-skipped`, `non-document-skipped`, `error` | `ok` = cleaned and met every target |

Ink candidates are measured against the local paper brightness (9x9 maximum), so a page photographed
in deep shadow is scored fairly: shadowed paper is not counted as ink, while faint pencil strokes
still count and their darkening from the tone curve + unsharp mask is visible in `Ink dark %`.

`ok` requires: cleaned + white >= 60% + ink kept >= 90% + ink dark after >= before + vivid kept >= 95%.
`review` means the cleaner ran but one target was missed — inspect the before/after PNG.
`colour-photo-skipped` means it looked like an ordinary colour photo and was left untouched (safe).

These are automated heuristics, not a substitute for looking at the output. For a release sign-off,
review every `review` and `error` row and a sample of `ok` rows at full resolution; pay attention to
faint pencil, small Urdu/Nastaliq text, coloured highlighter and photos of screens.

## Suggested test batches

- 20–50 photos of printed documents under: daylight, tungsten/yellow room light, single-side shadow, flash glare, low light.
- Thermal receipts and bank slips (faint/grey print, coloured logos).
- Handwriting (blue/black pen), signatures, round blue/purple rubber stamps.
- Tinted/yellowed paper, notebook pages, Urdu/Arabic and English pages.
- Negative controls that **must be skipped**: landscapes, people, food, colourful posters, dark-mode screenshots.

The harness self-test (`PhotoBatchTest`) creates a synthetic dim paper photo plus a colour photo and checks
the cleaner, skip classification and all three report files; it runs as part of `:core:test`.
