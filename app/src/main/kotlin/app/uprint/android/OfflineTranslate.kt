package app.uprint.android

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

enum class TranslateLang(val mlKitCode: String, val shortLabel: String) {
    ENGLISH(TranslateLanguage.ENGLISH, "EN"),
    URDU(TranslateLanguage.URDU, "UR"),
    ARABIC(TranslateLanguage.ARABIC, "AR"),
    HINDI(TranslateLanguage.HINDI, "HI"),
    BENGALI(TranslateLanguage.BENGALI, "BN"),
}

/**
 * On-device ML Kit translation. Language models download on demand the first time a pair is used
 * and stay cached locally afterwards so subsequent translations work offline.
 */
object OfflineTranslate {
    fun sourceLangFor(ocrLang: OcrLanguage): TranslateLang = when (ocrLang) {
        OcrLanguage.LATIN -> TranslateLang.ENGLISH
        OcrLanguage.URDU -> TranslateLang.URDU
        OcrLanguage.ARABIC -> TranslateLang.ARABIC
        OcrLanguage.HINDI -> TranslateLang.HINDI
        OcrLanguage.BENGALI -> TranslateLang.BENGALI
    }

    suspend fun translate(text: String, source: TranslateLang, target: TranslateLang): String {
        val clean = text.trim()
        if (clean.isEmpty() || source == target) return clean
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(source.mlKitCode)
            .setTargetLanguage(target.mlKitCode)
            .build()
        val translator = Translation.getClient(options)
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitMlTask()
            return translator.translate(clean).awaitMlTask()
        } finally {
            translator.close()
        }
    }
}

private suspend fun <T> Task<T>.awaitMlTask(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { if (c.isActive) c.resume(it) }
    addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
    addOnCanceledListener { c.cancel() }
}
