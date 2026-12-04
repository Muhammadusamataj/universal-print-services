# Saved printers/history are stored by enum *name* (valueOf), so keep enum names stable.
-keepclassmembers enum app.uprint.core.** { *; }
-keepclassmembers enum app.uprint.android.** { *; }
# Keep readable stack traces in crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
