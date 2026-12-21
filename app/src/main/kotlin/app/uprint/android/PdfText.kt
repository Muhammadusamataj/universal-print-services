package app.uprint.android

/** True when a PDF's text layer has enough real content to be worth exporting. */
internal fun documentTextIsUsable(text: String): Boolean = text.count { it.isLetterOrDigit() } >= 10
