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
        if (cyr >= CYRILLIC_SCREEN_MIN) {
            // ARALASH ekran: ikkala alifbodagi so'z bor. MUHIM: hatto kirill
            // USTUN bo'lsa ham (masalan ruscha tarjima ro'yxati, ichida bir-ikki
            // o'zbekcha lotin so'z), Tesseract lotin so'zlarni kirill
            // lookalike'ga aylantirib buzadi ("Xayr" -> "Хауг",
            // "Ko'rishguncha" -> "Копепдипспа"). Shuning uchun ekranda kamida
            // bir nechta lotin harf bo'lsa — ML Kit lotin natijasi bilan
            // solishtiramiz va shu joydagi lotin so'zlarni tiklaymiz.
            if (lat >= CYRILLIC_SCREEN_MIN) {
                val ml = recognizeMlKit(bmp)
                Log.d(TAG, "Mixed screen (cyr=$cyr lat=$lat) -> ML Kit + Tesseract merge")
                // DIQQAT: avval ML Kit matnida 'ŭ'/'ő' (o'zbekcha apostrof)
                // uchrasa butun merge bekor qilinardi — natijada Tesseract
                // "va"->"ма"->"ma", "Xayr"->"Хауг", "Iltimos"->"IItimos",
                // "zarur"->"2агиг" kabi xatolar tuzatilmasdan qolardi.
                // Endi bunday so'zlar merge'da so'z darajasida o'tkazib
                // yuboriladi (bestOverlappingLatinWord), qolgan so'zlar esa
                // ML Kit bilan solishtiriladi.
                return mergeMixed(tess, ml)
            }
            // Kirill deyarli yolg'iz (lotin oz): faqat Tesseract + sanitizer.
            // Bu yerda ML Kit yaramaydi (u kirillni garbage o'qiydi:
            // "адрес" -> "anpec").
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
     * Lotin harfiga o'xshab ketadigan, lekin "aniq kirill" hisoblanmaydigan
     * harflar (г ~ r, п ~ n, л ~ n). Bular so'zning lotin yoki kirill ekanini
     * bir o'zi hal qila olmaydi.
     */
    private val AMBIGUOUS_CYRILLIC = setOf('г', 'п', 'л', 'Г', 'П', 'Л')

    // Rus tilida tez-tez uchraydigan va faqat "lookalike" (lotin harfiga
    // o'xshash) harflardan iborat so'zlar. Ularni lotinga aylantirish yoki
    // ML Kit bilan almashtirish MUMKIN EMAS, aks holda "Нет" -> "Net",
    // "На" -> "Na", "она" -> "ona" kabi buzilishlar chiqadi.
    private val RUSSIAN_KEEP = setOf(
        "он", "она", "оно", "но", "по", "то", "со", "на", "от", "во", "не", "ее", "его", "ему",
        "кто", "как", "так", "там", "тут", "нет", "все", "вас", "нам", "нас", "вам", "сам", "сама",
        "про", "пока", "год", "гора", "много", "круг", "что", "это", "эта", "эти", "тот", "та", "те",
        "вы", "мы", "ты", "я", "их", "им", "ей", "ещё", "еще", "уже", "или", "для", "при", "без",
        "под", "над", "через", "да", "до", "за", "из", "об", "ни",
        // "утро" faqat lookalike harflardan iborat (у,т,р,о) — himoyasiz
        // "ytro" ga aylanardi.
        "утро", "утра", "утром", "утру"
    )

    /** Aniq kirill harf (д, ж, з, и, ь, ю... — lotinga o'xshamaydi). */
    private fun isDefinitelyCyrillic(c: Char) =
        isCyrillic(c) && c !in CYRILLIC_TO_LATIN && c !in AMBIGUOUS_CYRILLIC

    /**
     * Bitta-harfli shovqin bo'lagi: Tesseract ba'zan bitta so'zni bo'laklarga
     * bo'lib yuboradi va o'sha bo'lak ikki qo'shni so'z orasiga "qisilib"
     * turadi (masalan "адрес"+"м"+"IPv6" -> "м" ikki tomondan ham tig'iz).
     * Faqat shu holatni shovqin deb hisoblaymiz. Yolg'iz yoki bir tomoni
     * ochiq turgan haqiqiy bitta harflar ("и", "в", "у") saqlanadi.
     */
    private fun isFragmentNoise(w: TextSelectView.W, all: List<TextSelectView.W>): Boolean {
        if (w.text.length != 1) return false
        // Raqamni (masalan "0") hech qachon "shovqin" deb tashlamaymiz —
        // u haqiqiy ma'lumot, ikki so'z orasida tig'iz bo'lsa ham.
        if (w.text[0].isDigit()) return false
        // Tinish belgilari (—, /, •) faqat MATN qatorida saqlanadi. Yolg'iz
        // gorizontal chiziq (UI divider) qatorida so'z bo'lmaydi — uni
        // tashlaymiz, aks holda "—" matn oxiriga qo'shilib qoladi.
        if (w.text[0] in "—–-/•·")
            return all.none { o -> o !== w && o.line == w.line && o.text.any { it.isLetterOrDigit() } }
        val h = w.box.height().coerceAtLeast(1f)
        val touch = h * 0.1f
        var leftTouch = false; var rightTouch = false
        for (o in all) {
            if (o === w || o.line != w.line) continue
            when {
                o.box.right <= w.box.left -> if (w.box.left - o.box.right < touch) leftTouch = true
                o.box.left >= w.box.right -> if (o.box.left - w.box.right < touch) rightTouch = true
                else -> { leftTouch = true; rightTouch = true } // kesishib turadi
            }
        }
        return leftTouch && rightTouch
    }

    /** Box bilan eng ko'p ustunlik bergan (overlap) lotin ML Kit so'zini topadi. */
    private fun bestOverlappingLatinWord(box: RectF, ml: List<TextSelectView.W>): TextSelectView.W? {
        var best: TextSelectView.W? = null
        var bestFrac = 0.35f
        val area = (box.right - box.left) * (box.bottom - box.top)
        if (area <= 0f) return null
        for (m in ml) {
            if (!m.text.any { isLatin(it) }) continue
            // ML Kit o'zbekcha "o‘/g‘" ni "ŭ"/"ő" deb yozishi mumkin. Bunday
            // so'z bilan almashtirmaymiz — Tesseract o'qishi saqlanadi.
            if (m.text.any { it == 'ŭ' || it == 'ő' }) continue
            val left = maxOf(box.left, m.box.left); val right = minOf(box.right, m.box.right)
            val top = maxOf(box.top, m.box.top); val bottom = minOf(box.bottom, m.box.bottom)
            if (left >= right || top >= bottom) continue
            val frac = ((right - left) * (bottom - top)) / area
            if (frac > bestFrac) { bestFrac = frac; best = m }
        }
        return best
    }

    /**
     * Aralash (lotin ustun) ekran uchun: Tesseract so'zlaridan aniq kirill
     * harfi BO'LMAGANLARINI shu joydagi ML Kit lotin o'qishi bilan
     * almashtiradi (box va qator Tesseract'dan olinadi — tartib saqlanadi).
     * Aniq kirill so'zlar ("Использовано") Tesseract'dan qoladi.
     */
    private fun mergeMixed(tess: Result, ml: Result): Result {
        if (tess.words.isEmpty()) return tess
        val mlWords = ml.words
        val replaced = tess.words.map { w ->
            val text = w.text
            // Lug'atdagi aniq tuzatishlarni ML Kit bilan solishtirishdan
            // OLDIN qo'llaymiz ("Кесп" -> "вечер", "Хауг" -> "Xayr",
            // "2агиг" -> "zarur"). Aniq tuzatish ishonchli — uni ML Kit
            // o'qishi bilan almashtirmaymiz.
            val fixed = TextSanitizer.fixRussianOcr(text)
            if (fixed != text) {
                TextSelectView.W(fixed, w.box, w.line)
            } else {
                val lower = text.lowercase()
                // Bitta harf (kirill "в", "у") yoki ruscha keng tarqalgan
                // lookalike so'z ("Нет", "На", "утро") — almashtirmaymiz.
                if (text.length == 1 || lower in RUSSIAN_KEEP) w
                else {
                    val definite = text.any { isDefinitelyCyrillic(it) }
                    val m = bestOverlappingLatinWord(w.box, mlWords)
                    val mText = m?.let { TextSanitizer.fixRussianOcr(it.text) }
                    // ML Kit natijasi o'zbekcha apostrofga ega bo'lsa ("Ko'rishguncha")
                    // yoki Tesseract so'zida aniq kirill yo'q bo'lsa — almashtiramiz.
                    // Aniq kirill so'zni (masalan ruscha "адрес") faqat ML Kit
                    // o'zbekcha apostrof bersa almashtiramiz — aks holda buziladi.
                    val mlLooksUzbek = mText != null && (mText.contains('\'') || mText.contains('\u2018') || mText.contains('\u2019'))
                    // "2агиг" kabi raqam bilan boshlanib, qolgani kirill bo'lgan
                    // so'z — Tesseract lotin so'zni buzib o'qiganining belgisi.
                    val digitCyrMix = text.length >= 3 && text[0].isDigit() &&
                        text.drop(1).all { isCyrillic(it) }
                    if ((!definite || digitCyrMix || (mlLooksUzbek && text.length >= 4)) &&
                        mText != null && mText.count { isLatin(it) } >= 1)
                        TextSelectView.W(mText, w.box, w.line)
                    else w
                }
            }
        }
        // Tesseract umuman o'qimagan so'z/belgilarni ML Kit'dan qo'shamiz
        // (masalan "Uzr", "Xayrli", "2.", "—", "/"). Bu faqat Tesseract
        // qutisi bilan qoplanmagan joylarga tegadi.
        val merged = replaced + addMissingMlWords(tess.words, mlWords)
        return sanitizeTesseractWords(Result(tess.text, merged))
    }

    /** Tesseract o'tkazib yuborgan, ML Kit topgan so'z/belgilarni qo'shadi. */
    private fun addMissingMlWords(
        tess: List<TextSelectView.W>, ml: List<TextSelectView.W>
    ): List<TextSelectView.W> {
        if (tess.isEmpty() || ml.isEmpty()) return emptyList()
        val out = mutableListOf<TextSelectView.W>()
        for (m in ml) {
            val raw = m.text.trim()
            if (raw.isEmpty()) continue
            val isPunct = raw in TesseractOcr.PUNCT_KEEP
            if (isPunct) {
                if (raw.length != 1) continue
            } else {
                // ML Kit kirillni lotin axlat deb o'qishi mumkin — bunday
                // so'zlarni qo'shmaymiz. Faqat yo'qolgan lotin/raqamli
                // so'zlar (uzunligi >= 2) qo'shiladi.
                if (raw.length < 2 || !raw.any { isLatin(it) || it.isDigit() }) continue
                if (raw.any { isCyrillic(it) || it == 'ŭ' || it == 'ő' }) continue
            }
            val mb = m.box
            val mArea = (mb.width() * mb.height()).coerceAtLeast(1f)
            var overlaps = false
            for (w in tess) {
                val wb = w.box
                val l = maxOf(mb.left, wb.left); val r = minOf(mb.right, wb.right)
                val t = maxOf(mb.top, wb.top); val b = minOf(mb.bottom, wb.bottom)
                if (l < r && t < b) {
                    val inter = (r - l) * (b - t)
                    val wArea = (wb.width() * wb.height()).coerceAtLeast(1f)
                    if (inter / minOf(mArea, wArea) >= 0.15f) { overlaps = true; break }
                }
            }
            if (overlaps) continue
            var line = -1
            var bestDy = Float.MAX_VALUE
            for (w in tess) {
                val dy = kotlin.math.abs(w.box.centerY() - mb.centerY())
                val h = maxOf(w.box.height(), mb.height()).coerceAtLeast(1f)
                if (dy <= h * 0.7f && dy < bestDy) { bestDy = dy; line = w.line }
            }
            if (line < 0) continue
            val fixed = TextSanitizer.fixRussianOcr(raw)
            out.add(TextSelectView.W(fixed, RectF(mb), line))
        }
        return out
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

        // 1. Faqat qo'shni so'zga "yopishib" qolgan bitta-harfli bo'laklarni
        //    olib tashlaymiz ("адрес"+"м"+"IPv6"). Yolg'iz turgan haqiqiy
        //    bitta harflar (ro'yxat "а)", bog'lovchilar "и", "в", "у") saqlanadi.
        val filtered = r.words.filterNot { isFragmentNoise(it, r.words) }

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
                // Bitta harfni lotinga aylantirmaymiz: kirill "в", "у" bu
                // ruscha SO'Z bo'lishi mumkin ("b", "y" EMAS). Ruscha
                // keng tarqalgan so'zlarni ham aylantirmaymiz ("Нет" -> "Net"
                // bo'lmasin). Faqat ko'p harfli boshqa so'zlar (masalan "Ру4")
                // lotin xatosi bo'lishi ehtimoli yuqori — ularnigina o'giramiz.
                step1 == text && step1.length >= 2 &&
                    step1.lowercase() !in RUSSIAN_KEEP &&
                    isPureLookalikeWord(step1) ->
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

        // 4. Kontekstli tuzatishlar: Tesseract "Ha" (o'zbekcha) ni kirill "На",
        //    "Не" (ruscha) ni lotin "He" deb o'qishi mumkin. Qo'shni so'z
        //    tilini tekshirib qaytaramiz.
        for (i in out.indices) {
            val w = out[i]
            if (w.text == "На") {
                val prev = out.filterIndexed { j, o ->
                    j != i && o.line == w.line && o.text.any { it.isLetter() } &&
                        o.box.centerX() < w.box.centerX()
                }.maxByOrNull { it.box.centerX() }
                if (prev != null && prev.text.trim { !it.isLetter() }.lowercase() == "да")
                    out[i] = TextSelectView.W("Ha", w.box, w.line)
            } else if (w.text == "He") {
                // "He понимаю" — lotin "He" dan keyin darhol kirill so'z.
                // "He — Он" kabi qatorlarda orada tinish belgisi bo'ladi,
                // shuning uchun eng yaqin o'ngdagi token (belgi ham) olinadi.
                val next = out.filterIndexed { j, o ->
                    j != i && o.line == w.line && o.box.centerX() > w.box.centerX()
                }.minByOrNull { it.box.centerX() }
                if (next != null && next.text.any { it.isLetter() } &&
                    next.text.any { isCyrillic(it) } && next.text.none { isLatin(it) })
                    out[i] = TextSelectView.W("Не", w.box, w.line)
            }
        }

        // 5. Qatorlar orasiga \n, bir qator ichida so'zlar orasiga bo'sh joy.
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
                    val isPunct = tx in TesseractOcr.PUNCT_KEEP
                    if (tx.isEmpty() || (!tx.any { it.isLetterOrDigit() } && !isPunct)) continue
                    if (isPunct) {
                        // "—", "•", "/" kabi belgilar balandligi 1-2px bo'ladi.
                        if (box.height() < 1 || box.width() < 1) continue
                    } else if (box.height() < 4 || box.width() < 2) continue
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
