package app.uprint.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

/** Target of the Print Service "addPrintersActivity": opened from Android Settings > Printing. */
class AddPrinterActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = PrinterStore(applicationContext)
        setContent { AppTheme { AddPrinterScreen(store, onDone = { finish() }) } }
    }
}
