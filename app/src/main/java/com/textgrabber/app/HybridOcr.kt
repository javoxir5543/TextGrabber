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

/**
 * Ikki dvigatelni birlashtiruvchi qatlam:
 *  - ML Kit  — lotin (ingliz, o'zbek-lotin) uchun tez va aniq; kirillni bilmaydi.
 *  - Tesseract — kirill (rus, o'zbek-kirill) uchun yagona variant.
 *
 * Avval `en` tili ham Tesseract'ga yuborilardi, shuning uchun ingliz matni
 * (v1.2 da "ML Kit only" bo'lgan holat) sekin va xato o'qilardi.
 */
object HybridOcr {
    private const val TAG = "OCR-DIAG"
    private val latinRecognizer: TextRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    data class Result(val text: String, val words: List<TextSelectView.W>)

    // Ekran kirill deb hisoblanadi, agar shuncha kirill harf topilsa.
    // ML Kit faqat LOTIN modeli, shuning uchun kirill ekranga u hech qachon
    // yordam bermaydi — o'tkazib yuboramiz (vaqt tejaladi, lotin axlatidan
    // qochamiz).
    private const val CYRILLIC_SCREEN_MIN = 3

    /** Belgilangan til `en` — faqat ML Kit (tez, aniq lotin). */
    fun recognizeMlKitOnly(bmp: Bitmap): Result = fixWords(recognizeMlKit(bmp))

    fun recognize(ctx: Context, bmp: Bitmap, lang: String): Result = recognizeRaw(ctx, bmp, lang)

    private fun recognizeRaw(ctx: Context, bmp: Bitmap, lang: String): Result {
        val l = lang.trim().lowercase()
        if (l == "en") return recognizeMlKitOnly(bmp)
        val code = TesseractOcr.langFor(l)
        val tess = TesseractOcr.recognize(ctx, bmp, code)
        val cyr = cyrillicCount(tess.text)
        if (l == "ru") {
            // Rus tili ham kirill ekran — ML Kit ishlatilmaydi, faqat
            // Tesseract + sanitizer (fixRussianOcr + tek-harfli shumlarni
            // olib tashlash + to'g'ri qator ajratish).
            return sanitizeTesseractWords(tess)
        }

        // auto / uz: KIRILL ekranni aniqlash.
        //
        // DIQQAT: Tesseract aralash modeli ("uzb_cyrl+rus+eng") TOZA LOTIN
        // so'zlariga ham soxta kirill harflar qo'shadi ("Barcha" -> "Вагспа",
        // "amallari" -> "атаПап", "APK" -> "АРК"). Shu sababli "kirill ekran"
        // deb faqat kirill harflar KO'P va lotindan kamida UCHDAN-BIR bo'lsa
        // hisoblaymiz (cyr >= lat/2). Aks holda bu LOTIN ekran — uni ML Kit
        // lotin modeli toza o'qiydi, Tesseract emas.
        val lat = latinCount(tess.text)
        if (cyr >= CYRILLIC_SCREEN_MIN && cyr * 2 >= lat) {
            // Tesseract ikkala alifboni saqlaydi, lekin lotin so'zlarini
            // kirill o'tkirishigina o'qishi mumkin ("IPv4" -> "Ру4",
            // "IPv6" -> "1Руб"). Bu xatolarni TextSanitizer.fixRussianOcr
            // orqali so'z bo'yicha to'g'rilaymiz, box va qator joyini saqlab.
            //
            // ML Kit faqat LOTIN modelidir — u kirillni garbage deb o'qiydi
            // ("адрес" -> "anpec", "Поддержка" -> "noAnepk"). Shuning uchun
            // kirill ekranda ML Kit'ga O'TMAYMIZ, aks holda xato xarflar
            // qo'shiladi.
            Log.d(TAG, "Cyrillic screen (cyr=$cyr lat=$lat) -> Tesseract + sanitizer")
            return sanitizeTesseractWords(tess)
        }

        // Lotin ekrani (ingliz / o'zbek-lotin): ML Kit lotin modeli bilan
        // solishtirib, ko'proq haqiqiy so'z berganini olamiz. Avval ML Kit
        // faqat Tesseract "zaif" bo'lganda sinalardi, shuning uchun toza lotin
        // ekranlari o'rtacha Tesseract natijasida qolar edi -> matn yomon ajralardi.
        val ml = fixLookalikes(recognizeMlKit(bmp))
        if (ml.text.any { it == 'ŭ' || it == 'ő' }) return tess
        // Bu lotin ekran (kirill ko'p emas). ML Kit lotin modeli Tesseract'ning
        // aralash modelidan toza o'qiydi, shuning uchun ishonchliroq bo'lsa —
        // ML Kit natijasini olamiz.
        return if (score(ml) >= score(tess)) ml else tess
    }

    private fun score(r: Result) = r.words.sumOf { minOf(it.text.count { c -> c.isLetterOrDigit() }, 12) }
    private fun cyrillicCount(s: String) = s.count { it in 'Ѐ'..'ӿ' }
    private fun latinCount(s: String) = s.count { isLatin(it) }

    /** Lotin harfi (a-z, A-Z). */
    private fun isLatin(c: Char) = c in 'A'..'Z' || c in 'a'..'z'
    /** Kirill harf (Unicode kirill diapazoni). */
    private fun isCyrillic(c: Char) = c in 'Ѐ'..'ӿ'

    /**
     * Kirill harflarining lotin harflariga o'xshash nusxalari va ularning lotin ekvivalenti.
     * Tesseract kirill modeli lotin so'zlarini bunday harflarga aylatishi mumkin
     * (masalan, "IPv4" -> "Ру4"). Faqat so'zda real kirill harf (д, ж, з, и, й,
     * л, п, ф, ц, ч, ш, щ, б, г, э, ы, ъ, ь, ё, ю, я) yo'q bo'lsa, shu so'zni
     * lotiniga aylatamiz. Real kirill bor so'zlar ("адрес") saqlanadi.
     */
    private val CYRILLIC_TO_LATIN = mapOf(
        'А' to 'A', 'а' to 'a',
        'В' to 'B', 'в' to 'b',
        'Е' to 'E', 'е' to 'e',
        'К' to 'K', 'к' to 'k',
        'М' to 'M', 'м' to 'm',
        'Н' to 'N', 'н' to 'n',
        'О' to 'O', 'о' to 'o',
        'Р' to 'R', 'р' to 'r',
        'С' to 'S', 'с' to 's',
        'Т' to 'T', 'т' to 't',
        'Х' to 'X', 'х' to 'x',
        'у' to 'y', 'У' to 'Y'
    )

    /** Real kirill harf (lookalike emas, masalan д, ж, з, и, й, л, п, ф). */
    private fun isRealCyrillic(c: Char) = isCyrillic(c) && c !in CYRILLIC_TO_LATIN.keys

    /** So'zdan real kirill harf yo'q va hamma kirill harflar lookalike bo'lsa true. */
    private fun isPureLookalikeWord(word: String): Boolean {
        val hasCyrillic = word.any { isCyrillic(it) }
        val hasRealCyrillic = word.any { isRealCyrillic(it) }
        return hasCyrillic && !hasRealCyrillic
    }

    /** Kirill lookalike harflarni lotinga aylatadi (masalan "Ру4" -> "Ry4"). */
    private fun convertLookalikesToLatin(word: String): String {
        return word.map { c -> CYRILLIC_TO_LATIN[c] ?: c }.joinToString("")
    }

    /**
     * Tesseract so'zlarining har birini TextSanitizer.fixRussianOcr orqali
     * to'g'irlaydi (masalan "Ру4-адрес" -> "IPv4-адрес", "agpec" ->
     * "адрес"). Tek-harfli kirill "shum" so'zlarini (Tesseract xatosi)
     * olib tashlaydi. Qatorlarni Y-kordinata bo'yicha to'g'ri aniqlaydi,
     * shuning uchun matn qator-qator to'g'ri chiqadi.
     *
     * ML Kit faqat LOTIN modelidir — u kirillni garbage deb o'qiydi
     * ("адрес" -> "anpec"). Shuning uchun kirill ekranda ML Kit'ga o'tmaymiz,
     * faqat Tesseract + sanitizer ishlatiladi.
     */
    private fun sanitizeTesseractWords(r: Result): Result {
        if (r.words.isEmpty()) return r

        // 1. Tek-harfli kirill "shum" so'zlarini olib tashlaymiz
        //    (Tesseract shunchaki nuqtalar/xarflarini alohida so'z deb
        //    aniqlay oladi). Haqiqiy bitta-harfli sozlar (lotin "a", "I" va h.k.)
        //    saqlanadi.
        val filtered = r.words.filterNot { w ->
            w.text.length == 1 && w.text.any { isCyrillic(it) }
        }

        // 2. Har bir so'zni qayta qayta to'g'iramiz:
        //    a) Avval fixRussianOcr aniq xatolarni to'zatadi (masalan
        //       "РУу4" -> "IPv4", "Ру4-адрес" -> "IPv4-адрес").
        //    b) Agar so'z hali ham faqat lotin-ga o'xshash kirill harflardan
        //       iborat bo'lsa (real kirill yo'q) va o'zgarmagan bo'lsa —
        //       ularni lotinga aylatamiz (masalan "Ру4" -> "Ry4").
        //    c) Real kirill bor so'zlar ("адрес") saqlanadi.
        val fixed = filtered.map { w ->
            val text = w.text
            val step1 = TextSanitizer.fixRussianOcr(text)
            val converted = when {
                step1 == text && isPureLookalikeWord(step1) ->
                    convertLookalikesToLatin(step1)
                else -> step1
            }
            val ft = TextSanitizer.fixRussianOcr(converted)
            if (ft == text) w else TextSelectView.W(ft, w.box, w.line)
        }

        if (fixed.isEmpty()) return Result("", emptyList())

        // 3. Y-kordinata bo'yicha to'g'ri qator raqamlarini beramiz (fixWords mantigi).
        val h = fixed.map { it.box.height() }.sorted().let { it[it.size / 2].coerceAtLeast(1f) }
        val sorted = fixed.sortedWith(
            compareBy<TextSelectView.W> { Math.round(it.box.centerY() / (h * 0.7f)) }
                .thenBy { it.box.left }
        )
        val out = mutableListOf<TextSelectView.W>()
        var line = -1
        var lastY = -1f
        for (w in sorted) {
            if (lastY < 0f || kotlin.math.abs(w.box.centerY() - lastY) > h * 0.7f) {
                line++; lastY = w.box.centerY()
            }
            out.add(TextSelectView.W(w.text, w.box, line))
        }

        // 4. Qatorlar orasiga \n, bir qator ichida so'zlar orasiga bo'sh joy.
        val sb = StringBuilder(); var last = -1
        for (w in out) {
            if (last != -1 && w.line != last) sb.append('\n')
            else if (sb.isNotEmpty()) sb.append(' ')
            sb.append(w.text); last = w.line
        }
        return Result(sb.toString().trim(), out)
    }

    /**
     * ML Kit natijasiga qator raqamlarini qayta berish va noto'g'ri tartibni
     * to'g'rilash. Avval qator raqami blok/line tartibida berilardi va
     * qo'shni blokdagi bir qatorli matn keyingi qatorga tushib qolardi
     * (nusxalanganda so'zlar aralashardi).
     */
    private fun fixWords(r: Result): Result {
        if (r.words.isEmpty()) return r
        val h = r.words.map { it.box.height() }.sorted().let { it[it.size / 2].coerceAtLeast(1f) }
        val sorted = r.words.sortedWith(
            compareBy<TextSelectView.W> { Math.round(it.box.centerY() / (h * 0.7f)) }
                .thenBy { it.box.left }
        )
        val out = mutableListOf<TextSelectView.W>()
        var line = -1
        var lastY = -1f
        for (w in sorted) {
            if (lastY < 0f || kotlin.math.abs(w.box.centerY() - lastY) > h * 0.7f) { line++; lastY = w.box.centerY() }
            out.add(TextSelectView.W(w.text, w.box, line))
        }
        val sb = StringBuilder()
        var last = -1
        for (w in out) {
            if (last != -1 && w.line != last) sb.append('\n') else if (sb.isNotEmpty()) sb.append(' ')
            sb.append(w.text); last = w.line
        }
        return Result(sb.toString().trim(), out)
    }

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
