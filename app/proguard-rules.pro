# Saved printers/history are stored by enum *name* (valueOf), so keep enum names stable.
-keepclassmembers enum app.uprint.core.** { *; }
-keepclassmembers enum app.uprint.android.** { *; }
# Keep readable stack traces in crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- :core print engine ---
# Kept whole: the driver registry and stored profile ids are looked up by name, and the engine is
# the app's most critical path. It is a small module, so the size cost is minor.
-keep class app.uprint.core.** { *; }

# --- ML Kit (document scanner + text recognition + code scanner) ---
# Models and detectors are loaded dynamically by class name.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_barcode_** { *; }
-keep class com.google.android.gms.common.internal.** { *; }
-keep class com.google.android.odml.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn com.google.mlkit.**

# --- Tesseract4Android / Leptonica (offline Urdu/Arabic/Bengali/Hindi OCR) ---
# Native bridge classes and JNI entry points are resolved by name from C++.
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
-dontwarn com.googlecode.tesseract.android.**
-dontwarn com.googlecode.leptonica.android.**

# --- PDFBox-Android (lossless page assembly, PDF/A, text extraction) ---
# Written/read through reflection for COS dictionaries and font cmap tables.
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn org.bouncycastle.**
-dontwarn javax.xml.**
-dontwarn java.awt.**

# --- JSON / coroutines used by project metadata and printing ---
-keep class org.json.** { *; }
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# --- LiteRT / TensorFlow Lite (Real-ESRGAN x4 upscaler) ---
# The Interpreter is constructed directly and loads native kernels reflectively.
-keep class org.tensorflow.lite.** { *; }
-keep class com.google.ai.edge.litert.** { *; }

# --- DataStore Preferences (printers, settings, history, print journal) ---
# Backed by protobuf-lite generated messages with reflective field access.
-keep class androidx.datastore.** { *; }
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite { <fields>; }

# PDFBox's optional JPEG2000 support is not bundled (JPX images inside PDFs are not decoded).
-dontwarn com.gemalto.jp2.**
