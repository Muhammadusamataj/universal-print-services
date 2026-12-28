# Real document photos — batch clean-up harness

Drop real phone photos of paper documents here (JPG/JPEG/PNG), then run:

```sh
./gradlew :core:photoBatch
```

On Windows:

```powershell
.\gradlew.bat :core:photoBatch "-PphotoBatchInput=C:\path\to\photos" "-PphotoBatchOut=C:\path\to\report"
```

Photos are only read locally (the cleaner is pure Kotlin, offline). This folder is **not** committed with personal photos; `samples/photos/.gitkeep` keeps the folder in Git.

The harness writes `photo-batch-report.csv`, `photo-batch-report.md`, `photo-batch-index.html` (before/after side-by-side) and cleaned PNG copies. See `docs/photo-batch-harness.md` for metrics and when to use it.
