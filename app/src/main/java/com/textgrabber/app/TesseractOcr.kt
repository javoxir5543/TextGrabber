package com.textgrabber.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import kotlin.math.min
import kotlin.math.sqrt

object TesseractOcr {
    private const val TAG = "OCR-DIAG"
    private const val TARGET_WIDTH = 1600f
    private const val MAX_SCALE = 2.0f
    private const val MAX_WORK_PIXELS = 9_000_000
    private const val TILE = 64
    private const val MIN_TILE_CONTRAST = 30
    private const val INK_MARGIN = 6
    private const val MIN_CONF = 15f
    private const val MIN_WORD_HEIGHT = 4f
    private const val MIN_WORD_WIDTH = 2f
    private const val MIN_REGION_SD = 6.0
    private val BLACK = 0xFF000000.toInt()
    private val WHITE = 0xFFFFFFFF.toInt()
    // Mazmunli tinish belgilari: matnda "—", "/", "•" kabi belgilar alohida
    // token bo'lib kelganda ham saqlanadi (avval "harf/raqam kerak" filtri
    // ularni butunlay o'chirardi).
    internal val PUNCT_KEEP = setOf("—", "–", "-", "/", "•", "·")

    private var tess: TessBaseAPI? = null
    private var currentLang: String? = null

    fun langFor(lang: String): String = when (lang.trim().lowercase()) {
        "ru", "rus", "rus+eng" -> "rus+eng"
        "en", "eng" -> "eng"
        "uz", "uzb_cyrl", "uzb_cyrl+eng" -> "uzb_cyrl+eng"
        // "auto" (va noma'lum tillar): biriktirilgan uchala modelni ishlatamiz,
        // shunda o'zbek (kirill), rus va ingliz/lotin matni ham o'qiladi.
        // Avvalgi "rus+eng" standarti uzb_cyrl'ni UMUMAN yuklamasdi, shuning
        // uchun o'zbekcha matn yomon tanilardi -> "rasmdan matn ajratilmaydi".
        else -> "uzb_cyrl+rus+eng"
    }

    private fun ensureData(ctx: Context): String {
        val dir = File(ctx.filesDir, "tessdata"); dir.mkdirs()
        for (name in listOf("rus.traineddata", "uzb_cyrl.traineddata", "eng.traineddata")) {
            val out = File(dir, name)
            if (!out.exists() || out.length() == 0L) {
                try { ctx.assets.open("tessdata/$name").use { i -> out.outputStream().use { i.copyTo(it) } } }
                catch (e: Exception) { Log.w(TAG, "traineddata missing: $name") }
            }
        }
        return ctx.filesDir.absolutePath
    }

    private fun obtainApi(ctx: Context, code: String): TessBaseAPI {
        tess?.let { ex ->
            if (currentLang == code) return ex
            try { ex.recycle() } catch (_: Exception) {}
            tess = null; currentLang = null
        }
        val path = ensureData(ctx)
        // Til nomzodlari: eng aniq (ko'p tilli) dan boshlab, muvaffaqiyatsiz
        // bo'lsa kichikroq to'plamlarga tushamiz. Shunda biror model yuklanmasa
        // ham OCR bo'sh qaytmaydi, ishlayveradi.
        val langs = linkedSetOf(code)
        if (code.contains("+")) {
            langs.add("uzb_cyrl+rus+eng")
            langs.add("rus+eng")
            langs.add("uzb_cyrl+eng")
        }
        langs.add("eng"); langs.add("rus"); langs.add("uzb_cyrl")
        for (lang in langs) {
            for (oem in intArrayOf(TessBaseAPI.OEM_LSTM_ONLY, TessBaseAPI.OEM_DEFAULT)) {
                val t = TessBaseAPI()
                val ok = try { t.init(path, lang, oem) } catch (e: Throwable) { false }
                if (ok) {
                    t.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                    try { t.setVariable("user_defined_dpi", "300") } catch (_: Exception) {}
                    tess = t; currentLang = code
                    Log.i(TAG, "init OK lang=$lang oem=$oem (requested=$code)")
                    return t
                }
                try { t.recycle() } catch (_: Exception) {}
            }
        }
        throw IllegalStateException("Tesseract init failed: $code")
    }

    private fun computeScale(w: Int, h: Int): Float {
        var s = (TARGET_WIDTH / w.coerceAtLeast(1)).coerceIn(1.0f, MAX_SCALE)
        val px = w.toLong() * h
        if (px * s * s > MAX_WORK_PIXELS) s = sqrt(MAX_WORK_PIXELS.toFloat() / px)
        return s.coerceAtLeast(1.0f)
    }

    private fun upscaleGrayscale(src: Bitmap, scale: Float): Bitmap {
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        p.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        Canvas(out).drawBitmap(src, null, Rect(0, 0, w, h), p)
        return out
    }

    private fun luminanceOf(bmp: Bitmap): ByteArray {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val bl = c and 0xFF
            out[i] = ((r * 77 + g * 151 + bl * 28) shr 8).toByte()
        }
        return out
    }

    /**
     * Soxta box filtri: box ichidagi yorqinlik standart og'ishi.
     * Haqiqiy matn = kontrastli (sd >= 10). Tekis mato/barmoq/tugma = past.
     *
     * DIQQAT: avvalgi "minority-ink" sharti (frac in 0.05..0.45) olib tashlandi.
     * U butun box (so'z chegaralari bilan) bo'yicha hisoblanar va qalin/yupqa
     * shriftdagi haqiqiy so'zlarni rad etardi -> box'lar ko'rinmasdi.
     */
    private fun isTextRegion(lum: ByteArray, w: Int, h: Int, box: RectF): Boolean {
        val x0 = box.left.toInt().coerceIn(0, w - 1); val x1 = box.right.toInt().coerceIn(x0 + 1, w)
        val y0 = box.top.toInt().coerceIn(0, h - 1); val y1 = box.bottom.toInt().coerceIn(y0 + 1, h)
        var sum = 0L; var sumSq = 0L; var n = 0
        var minV = 255; var maxV = 0
        for (y in y0 until y1) { val row = y * w
            for (x in x0 until x1) {
                val v = lum[row + x].toInt() and 0xFF; sum += v; sumSq += v.toLong() * v; n++
                if (v < minV) minV = v; if (v > maxV) maxV = v
            } }
        if (n < 8) return false
        val mean = sum.toDouble() / n
        val sd = sqrt(maxOf(0.0, (sumSq.toDouble() / n) - mean * mean))
        // Yumshoq kontrast tekshiruvi: sd YOKI dinamik diapazon yetarli bo'lsa o'tadi.
        // Diapazon sharti och rangli/yupqa matnni saqlab qoladi (sd past bo'lsa ham).
        return sd >= MIN_REGION_SD || (maxV - minV) >= 60
    }

    private fun adaptiveBinarize(gray: Bitmap): Bitmap? {
        return try {
            val w = gray.width; val h = gray.height
            val lum = luminanceOf(gray)
            val gw = (w + TILE - 1) / TILE; val gh = (h + TILE - 1) / TILE
            val n = gw * gh
            val thr = IntArray(n); val inv = BooleanArray(n); val flat = BooleanArray(n)
            val hist = IntArray(256)
            for (ty in 0 until gh) for (tx in 0 until gw) {
                val ti = ty * gw + tx; java.util.Arrays.fill(hist, 0)
                val x0 = tx * TILE; val y0 = ty * TILE
                val x1 = min(w, x0 + TILE); val y1 = min(h, y0 + TILE)
                var total = 0; var sum = 0L
                for (y in y0 until y1) { val row = y * w
                    for (x in x0 until x1) { val v = lum[row + x].toInt() and 0xFF; hist[v]++; sum += v; total++ } }
                if (total == 0) { flat[ti] = true; continue }
                var acc = 0; var p2 = 0; var p98 = 255
                val lo = total * 2 / 100; val hi = total * 98 / 100
                for (v in 0..255) { acc += hist[v]; if (acc <= lo) p2 = v; if (acc <= hi) p98 = v }
                if (p98 - p2 < MIN_TILE_CONTRAST) { flat[ti] = true; continue }
                var wB = 0; var sumB = 0L; var bestVar = -1.0; var bestT = 127
                for (t in 0..255) { wB += hist[t]; if (wB == 0) continue
                    val wF = total - wB; if (wF == 0) break
                    sumB += t.toLong() * hist[t]
                    val mB = sumB.toDouble() / wB; val mF = (sum - sumB).toDouble() / wF
                    val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
                    if (between > bestVar) { bestVar = between; bestT = t } }
                thr[ti] = bestT
                var dark = 0; for (v in 0..bestT) dark += hist[v]
                inv[ti] = dark * 2 > total
            }
            val tx0s = IntArray(w); val tx1s = IntArray(w); val wxs = FloatArray(w)
            val half = TILE / 2f
            for (x in 0 until w) {
                val fx = ((x - half) / TILE).coerceIn(0f, (gw - 1).toFloat())
                val t0 = fx.toInt().coerceIn(0, gw - 1)
                tx0s[x] = t0; tx1s[x] = min(t0 + 1, gw - 1); wxs[x] = fx - t0
            }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val rowBuf = IntArray(w)
            for (y in 0 until h) {
                val fy = ((y - half) / TILE).coerceIn(0f, (gh - 1).toFloat())
                val ty0 = fy.toInt().coerceIn(0, gh - 1); val ty1 = min(ty0 + 1, gh - 1)
                val wy = fy - ty0; val rowOff = y * w
                val b0 = ty0 * gw; val b1 = ty1 * gw
                for (x in 0 until w) {
                    val tx0 = tx0s[x]; val tx1 = tx1s[x]; val wx = wxs[x]
                    val i00 = b0 + tx0; val i10 = b0 + tx1; val i01 = b1 + tx0; val i11 = b1 + tx1
                    val r00 = (1f - wx) * (1f - wy); val r10 = wx * (1f - wy)
                    val r01 = (1f - wx) * wy; val r11 = wx * wy
                    var ni = i00; var nw = r00
                    if (r10 > nw) { ni = i10; nw = r10 }
                    if (r01 > nw) { ni = i01; nw = r01 }
                    if (r11 > nw) { ni = i11 }
                    if (flat[ni]) { rowBuf[x] = WHITE; continue }
                    val polarity = inv[ni]
                    val w00 = if (flat[i00]) 0f else r00; val w10 = if (flat[i10]) 0f else r10
                    val w01 = if (flat[i01]) 0f else r01; val w11 = if (flat[i11]) 0f else r11
                    val wSum = w00 + w10 + w01 + w11
                    val t = (thr[i00] * w00 + thr[i10] * w10 + thr[i01] * w01 + thr[i11] * w11) / wSum
                    val v = lum[rowOff + x].toInt() and 0xFF
                    val ink = if (polarity) v > t + INK_MARGIN else v < t - INK_MARGIN
                    rowBuf[x] = if (ink) BLACK else WHITE
                }
                out.setPixels(rowBuf, 0, w, 0, y, w, 1)
            }
            out
        } catch (t: Throwable) { Log.w(TAG, "binarize fallback", t); null }
    }

    private class RawWord(val text: String, val box: RectF, val conf: Float, var line: Int = 0)

    /**
     * `adaptiveBinarize` natijasini teskari qilish (oq <-> qora).
     * Ba'zi ekranlarda matn och fonda qora bo'ladi va adaptiv Otsu noto'g'ri
     * polyarlik tanlaydi (masalan, ustuvor rasm/fon bo'lsa). Bunday holatda
     * teskari tasvir Tesseract uchun o'qiladigan bo'ladi. Natija keshlanmaydi
     * — faqat asosiy urinish bo'sh qaytganda chaqiriladi (vaqt tejash uchun).
     */
    private fun invertedBinarize(gray: Bitmap): Bitmap? {
        val base = adaptiveBinarize(gray) ?: return null
        return try {
            val w = base.width; val h = base.height
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val src = IntArray(w)
            val dst = IntArray(w)
            for (y in 0 until h) {
                base.getPixels(src, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val c = src[x]
                    val v = ((c shr 16) and 0xFF)
                    dst[x] = if (v > 127) BLACK else WHITE
                }
                out.setPixels(dst, 0, w, 0, y, w, 1)
            }
            out
        } catch (t: Throwable) { Log.w(TAG, "invert failed", t); null } finally { base.recycle() }
    }
    private class Pass(val words: List<RawWord>, val text: String, val score: Float) {
        fun toResult() = HybridOcr.Result(text, words.map { TextSelectView.W(it.text, RectF(it.box), it.line) })
    }

    /**
     * Ikki urinishni taqqoslash: avval haqiqiy so'z soni, keyin ishonch.
     * Faqat `score` (conf yig'indisi) bo'yicha taqqoslash xato edi: kam so'z
     * topgan urinish tasodifan yuqori ishonch bilan yutib ketardi.
     */
    private fun betterPass(a: Pass, b: Pass?): Boolean {
        if (b == null) return true
        val wa = a.words.size.toDouble(); val wb = b.words.size.toDouble()
        return if (wa != wb) wa > wb else a.score > b.score
    }

    private fun runPass(api: TessBaseAPI, bmp: Bitmap, srcLum: ByteArray, srcW: Int, srcH: Int, label: String): Pass {
        api.setImage(bmp); api.getUTF8Text()
        val sx = bmp.width.toFloat() / srcW.coerceAtLeast(1)
        val sy = bmp.height.toFloat() / srcH.coerceAtLeast(1)
        val maxArea = 0.30f * srcW * srcH
        val words = mutableListOf<RawWord>()
        val iter = api.resultIterator
        if (iter != null) {
            iter.begin()
            do {
                val text = iter.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                val r = iter.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                val conf = iter.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                val alnum = !text.isNullOrEmpty() && text.any { it.isLetterOrDigit() }
                val punctOnly = !text.isNullOrEmpty() && !alnum && text in PUNCT_KEEP
                if (!text.isNullOrEmpty() && r != null && conf >= MIN_CONF && (alnum || punctOnly)) {
                    val box = RectF(r.left / sx, r.top / sy, r.right / sx, r.bottom / sy)
                    val big = box.width() * box.height() > maxArea
                    // "—" kabi yupqa belgilar manba o'lchamida balandligi 2-3px
                    // bo'ladi va MIN_WORD_HEIGHT=4 ularni o'chirardi. Harflar
                    // uchun filtr qoladi, tinish belgilari uchun yumshatamiz.
                    val minH = if (punctOnly) 1f else MIN_WORD_HEIGHT
                    val minW = if (punctOnly) 1f else MIN_WORD_WIDTH
                    // Bitta harflar ham saqlanadi; yopishib qolgan bo'laklar
                    // HybridOcr.sanitizeTesseractWords'da filtrlanadi.
                    if (box.height() >= minH && box.width() >= minW &&
                        (!big || conf >= 70f) && (conf >= 60f || isTextRegion(srcLum, srcW, srcH, box)))
                        words.add(RawWord(text, box, conf))
                }
            } while (iter.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
            iter.delete()
        }
        assignLines(words)
        val text = buildText(words)
        val score = words.sumOf { it.conf.toDouble() }.toFloat()
        Log.i(TAG, "pass[$label] words=${words.size} score=${score.toInt()} sx=$sx sy=$sy")
        return Pass(words, text, score)
    }

    private fun assignLines(words: MutableList<RawWord>) {
        if (words.isEmpty()) return
        val heights = words.map { it.box.height() }.sorted()
        val medH = heights[heights.size / 2].coerceAtLeast(1f)
        // Band = oldingi qator so'zlarining VERTIKAL ORALIG'I, faqat markazi emas.
        // Avvalgi kod band markazini so'z markaziga tenglashtirar edi: bir qatorda
        // pastga surilgan (yoki kattaroq shriftli) keyingi so'z "yangi qator"
        // deb hisoblanib, matn va box'lar bo'linib ketardi.
        val ordered = words.sortedWith(compareBy<RawWord>({ it.box.centerY() }, { it.box.left }))
        var line = 0
        var bandCy = ordered[0].box.centerY()
        var bandTop = ordered[0].box.top
        var bandBottom = ordered[0].box.bottom
        ordered[0].line = 0
        val tol = medH * 0.6f
        for (i in 1 until ordered.size) {
            val w = ordered[i]
            val cy = w.box.centerY()
            val overlaps = w.box.top < bandBottom - tol && w.box.bottom > bandTop + tol
            if (cy - bandCy > tol && !overlaps) {
                line++
                bandCy = cy; bandTop = w.box.top; bandBottom = w.box.bottom
            } else {
                if (w.box.top < bandTop) bandTop = w.box.top
                if (w.box.bottom > bandBottom) bandBottom = w.box.bottom
                bandCy = (bandTop + bandBottom) / 2f
            }
            w.line = line
        }
        words.sortWith(compareBy<RawWord>({ it.line }, { it.box.left }))
    }

    private fun buildText(words: List<RawWord>): String {
        val sb = StringBuilder(); var last = -1
        for (w in words) {
            if (last != -1 && w.line != last) sb.append('\n') else if (sb.isNotEmpty()) sb.append(' ')
            sb.append(w.text); last = w.line
        }
        return sb.toString().trim()
    }

    @Synchronized
    fun recognize(ctx: Context, bmp: Bitmap, langCode: String = "rus+eng"): HybridOcr.Result {
        val code = langFor(langCode)
        val t0 = android.os.SystemClock.uptimeMillis()
        return try {
            val api = obtainApi(ctx, code)
            val scale = computeScale(bmp.width, bmp.height)
            val srcLum = luminanceOf(bmp)
            val gray = upscaleGrayscale(bmp, scale)
            try {
                var best: Pass? = null
                val binary = adaptiveBinarize(gray)
                if (binary != null) { try { best = runPass(api, binary, srcLum, bmp.width, bmp.height, "otsu") } finally { binary.recycle() } }
                val weak = best == null || best.words.size < 4 || (best.words.isNotEmpty() && best.score / best.words.size < 55f)
                if (weak) {
                    val second = runPass(api, gray, srcLum, bmp.width, bmp.height, "gray")
                    if (best == null || betterPass(second, best)) best = second
                }
                // Uchinchi urinish: past kontrastli (qorong'i fon, ko'k/qora
                // matn, rasm ustidagi yozuv) holatlar uchun INVERT qilingan
                // binarizatsiya. Avval faqat ikki urinish bor edi va bu
                // holatlarda natija butunlay bo'sh chiqardi -> "matn
                // ajratilmayapti".
                if (best == null || best.words.isEmpty()) {
                    val inv = invertedBinarize(gray)
                    if (inv != null) {
                        try {
                            val third = runPass(api, inv, srcLum, bmp.width, bmp.height, "inv")
                            if (best == null || betterPass(third, best)) best = third
                        } finally { inv.recycle() }
                    }
                }
                if (best != null) {
                    // Eng yaxshi natija tanlandi; API'ni keyingi chaqiruv uchun
                    // tayyor holatda qoldiramiz (setImage har safar o'zi qiladi).
                    Log.i(TAG, "best=${best.words.size} words")
                }
                val result = best?.toResult() ?: HybridOcr.Result("", emptyList())
                Log.i(TAG, "Tesseract[$code] src=${bmp.width}x${bmp.height} scale=$scale words=${result.words.size} time=${android.os.SystemClock.uptimeMillis() - t0}ms")
                result
            } finally { gray.recycle() }
        } catch (e: Throwable) { Log.e(TAG, "Tesseract failed", e); HybridOcr.Result("", emptyList()) }
    }
}
