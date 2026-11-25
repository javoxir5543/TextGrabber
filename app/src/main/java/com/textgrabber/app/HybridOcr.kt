package com.textgrabber.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

object HybridOcr {
    private const val TAG = "OCR-DIAG"
    private val latinRecognizer: TextRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    fun createRecognizer(): TextRecognizer = latinRecognizer
    data class Result(val text: String, val words: List<TextSelectView.W>)

    fun recognize(ctx: Context, bmp: Bitmap, lang: String): Result {
        val l = lang.trim().lowercase()
        if (l == "en") return recognizeMlKit(bmp)
        val code = TesseractOcr.langFor(l)
        val tess = TesseractOcr.recognize(ctx, bmp, code)
        val cyr = cyrillicCount(tess.text)
        if (l == "ru") return tess
        val weak = tess.words.size < 3 || (cyr == 0 && tess.words.size < 8)
        if (!weak) return tess
        val ml = fixLookalikes(recognizeMlKit(bmp))
        if (cyr >= 3 && cyrillicCount(ml.text) == 0) return tess
        if (ml.text.any { it == 'ŭ' || it == 'ő' }) return tess
        return if (score(ml) > score(tess)) ml else tess
    }

    private fun score(r: Result) = r.words.sumOf { minOf(it.text.count { c -> c.isLetterOrDigit() }, 12) }
    private fun cyrillicCount(s: String) = s.count { it in 'Ѐ'..'ӿ' }

    private fun fixLookalikes(r: Result): Result {
        if (r.words.isEmpty()) return r
        val out = mutableListOf<TextSelectView.W>(); var i = 0
        while (i < r.words.size) {
            val w = r.words[i]; val single = TextSanitizer.fixRussianOcr(w.text)
            if (single != w.text) { out.add(TextSelectView.W(single, w.box, w.line)); i++; continue }
            if (i + 1 < r.words.size) {
                val n = r.words[i + 1]
                if (n.line == w.line && TextSanitizer.fixRussianOcr(n.text) == n.text) {
                    val pair = w.text + " " + n.text; val fp = TextSanitizer.fixRussianOcr(pair)
                    if (fp != pair) { val u = RectF(w.box); u.union(n.box); out.add(TextSelectView.W(fp, u, w.line)); i += 2; continue }
                }
            }
            out.add(w); i++
        }
        val sb = StringBuilder(); var last = -1
        for (w in out) { if (last != -1 && w.line != last) sb.append('\n') else if (sb.isNotEmpty()) sb.append(' '); sb.append(w.text); last = w.line }
        return Result(sb.toString().trim(), out)
    }

    private fun recognizeMlKit(bmp: Bitmap): Result {
        return try {
            val image = InputImage.fromBitmap(bmp, 0)
            val t = Tasks.await(latinRecognizer.process(image), 15, TimeUnit.SECONDS)
            val words = mutableListOf<TextSelectView.W>()
            var li = 0
            for (block in t.textBlocks) for (line in block.lines) {
                // One line index per DETECTED line (not per element) so the
                // reconstructed text and the drawn boxes agree on line breaks.
                for (e in line.elements) {
                    val box = e.boundingBox ?: continue
                    val tx = e.text.trim()
                    if (tx.isEmpty() || !tx.any { it.isLetterOrDigit() }) continue
                    if (box.height() < 4 || box.width() < 2) continue
                    words.add(TextSelectView.W(tx, RectF(box), li))
                }
                li++
            }
            val sb = StringBuilder(); var last = -1
            for (w in words) { if (last != -1 && w.line != last) sb.append('\n') else if (sb.isNotEmpty()) sb.append(' '); sb.append(w.text); last = w.line }
            Result(sb.toString().trim(), words)
        } catch (e: Throwable) { Log.e(TAG, "ML Kit failed", e); Result("", emptyList()) }
    }
}
