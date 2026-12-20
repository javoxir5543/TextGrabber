package com.textgrabber.app

/**
 * Universal matn tozalash — TTS uchun.
 * Harf, raqam, whitespace va foydali punctuation qoldiriladi.
 * Emoji, bayroq, boshqa maxsus belgilar tashlanadi.
 */
object TextSanitizer {
    /**
     * OCR xatolarini tuzatish — HAR QANDAY keyingi konversiyadan OLDIN.
     * Barcha TTS yo'llari sanitize() dan o'tadi, shuning uchun bu yagona to'g'ri joy.
     * Bu yerga faqat aniq, tasdiqlangan OCR xatolari yoziladi.
     */
    
    fun fixOcrErrors(input: String): String {
        var t = input
        // OCR "0" (nol) raqamini "O"/"o"/"О"/"о" deb o'qishi mumkin. Faqat
        // RAQAM KONTEKSTIDA 0 ga o'giramiz — "O'zbek", "Ota", "Ok" so'zlari
        // (raqamsiz) saqlanadi.
        t = Regex("(?<=\\d)[OoОо]").replace(t) { "0" }
        t = Regex("[OoОо](?=\\d)").replace(t) { "0" }
        t = Regex("(?<=\\d[.,])[OoОо]").replace(t) { "0" }
        t = Regex("[OoОо](?=[.,]\\d)").replace(t) { "0" }
        // "O." / "O)" ro'yxat raqamlari -> "0." / "0)"
        t = Regex("""(?<![\p{L}\d])[OoОо](?=[.)]\s)""").replace(t) { "0" }
        // "O sinf", "O-variant" -> "0 sinf", "0-variant"
        t = Regex(
            "\\b[OoОо](?=[-.\\s]*(?:sinf|variant|bob|qism|bet|sahifa|dars|mavzu|misol|masala|sinif|" +
            "класс|вариант|глава|часть|страница|урок|пример|class|grade|chapter|part|page|lesson|example)\\b)",
            RegexOption.IGNORE_CASE
        ).replace(t) { "0" }
        return t
    }

    /**
     * Nusxalash (Copy) uchun: OCR xatolarini tuzatadi, LEKIN qator ko'chirishni
     * (\\n) saqlab qoladi. fixOcrErrors() oxirida "\\s+" -> " " qiladi, u esa
     * \\n ni ham yeb qo'yadi — shuning uchun har bir qatorni ALOHIDA tuzatamiz.
     * fixOcrErrors() ning o'zini o'zgartirmaymiz: sanitize() va TTS (ru-RU)
     * yo'li uning hozirgi xatti-harakatiga tayanadi.
     */
    fun fixOcrErrorsPreservingLines(input: String): String =
        input.split('\n').joinToString("\n") { fixOcrErrors(it) }.trim()


    fun fixRussianOcr(input: String): String {
        // Tesseract ba'zi so'zlarni lotin harflari bilan o'qib yuboradi
        var t = input
        val exactFixes = mapOf(
            "6unaŭH" to "Билайн",
            "6unaŭh" to "Билайн",
            "lanka 6es.." to "Папка без",
            "lanka őe3" to "Папка без",
            "lanka 6es" to "Папка без",
            "TocycnyrM" to "Госуслуги",
            "lepetoñyik" to "Переводчик",
            "KapTbl" to "Карты",
            "lovck" to "Поиск",
            "Ypancnó" to "Уралсиб",
            "Ha6op" to "Набор",
            // Tesseract kirill modeli lotin so'zlarini kirill o'tkirishiga
            // aylatishi mumkin (masalan "IPv4" -> "РУу4"). Bunday xorlashlarni
            // aniq to'g'irlaymiz.
            "Ру4-адрес" to "IPv4-адрес",
            "Ру4" to "IPv4",
            "РУу4-адрес" to "IPv4-адрес",
            "РУу4" to "IPv4",
            "1Руб-адрес" to "IPv6-адрес",
            "1Руб" to "IPv6",
            "1Р-адрес" to "IP-адрес",
            "1Р" to "IP",
            "IPy4-адрес" to "IPv4-адрес",
            "IPy4" to "IPv4",
            "IPV6-адрес" to "IPv6-адрес",
            "IPV6" to "IPv6",
            "IP-anpec" to "IP-адрес",
            "IP-agpec" to "IP-адрес",
            "anpec" to "адрес",
            "agpec" to "адрес",
            // Tesseract "API" ni "AR!" deb o'qishi mumkin.
            "Поддержка AR!" to "Поддержка API",
            "AR!" to "API",
            // Tesseract kirill modeli "RTCPeerConnection" ni
            // "ЕКТСРеегСоппесПог" deb xato o'qishi mumkin.
            "ЕКТСРеегСоппесПог" to "RTCPeerConnection",
            // Foydalanuvchi skrinshotlarida tasdiqlangan xatolar:
            // "Xayr" -> "Хауг", "вечер" -> "Кесп", "Iltimos" -> "IItimos",
            // "zarur" -> "2агиг".
            "Хауг!" to "Xayrli",
            "хауг!" to "Xayrli",
            "Хау!" to "Xayrli",
            "хау!" to "Xayrli",
            "Хауг" to "Xayr",
            "хауг" to "Xayr",
            "Заюгп" to "Salom",
            "заюгп" to "Salom",
            "Кесп" to "вечер",
            "кесп" to "вечер",
            "IItimos" to "Iltimos",
            "Iitimos" to "Iltimos",
            "2агиг" to "zarur",
            // Tesseract kirill "Ь" ni "Б" deb o'qishi mumkin:
            // "ОСЕЛЬТАМИВИР" -> "ОСЕЛБТАМИВИР".
            "ОСЕЛБТАМИВИР" to "ОСЕЛЬТАМИВИР",
            "Оселбтамивир" to "Осельтамивир",
            "оселбтамивир" to "осельтамивир"
        )
        
        for ((wrong, right) in exactFixes) {
            t = t.replace(wrong, right)
        }
        // "Yo'q" Tesseract/ML Kit tomonidan "Yog"/"Yoq" deb o'qilishi mumkin.
        // So'z chegarasi bilan almashtiramiz ("yogurt" kabi so'zlar buzilmasin).
        t = Regex("""\b(?:Yog|Yoq)\b""", RegexOption.IGNORE_CASE).replace(t) { "Yo'q" }
        return t
    }

    fun sanitize(text: String): String {
        // Eng birinchi qadam: OCR xatolarini tozalash
        val fixedText = fixOcrErrors(text)
        return try {
            val sb = StringBuilder()
            var i = 0
            while (i < fixedText.length) {
                val cp = fixedText.codePointAt(i)
                val cc = Character.charCount(cp)
                val keep = when {
                    Character.isLetterOrDigit(cp) -> true
                    Character.isWhitespace(cp) -> true
                    cp == '.'.code || cp == ','.code || cp == '!'.code || cp == '?'.code ||
                    cp == ':'.code || cp == ';'.code || cp == '-'.code || cp == '_'.code ||
                    cp == '/'.code || cp == '('.code || cp == ')'.code ||
                    cp == '['.code || cp == ']'.code || cp == '{'.code || cp == '}'.code ||
                    cp == '"'.code || cp == '\''.code || cp == '«'.code || cp == '»'.code ||
                    cp == '\u2018'.code || cp == '\u2019'.code ||
                    cp == '\u201C'.code || cp == '\u201D'.code ||
                    cp == '\u2014'.code || cp == '\u2013'.code ||
                    cp == '%'.code || cp == '+'.code || cp == '='.code ||
                    cp == '&'.code || cp == '@'.code || cp == '#'.code || cp == '*'.code -> true
                    cp == 0x02BB || cp == 0x02BC || cp == 0x2018 || cp == 0x2019 -> true
                    else -> false
                }
                if (keep) sb.appendCodePoint(cp)
                i += cc
            }
            var result = sb.toString().replace(Regex("\\s+"), " ").trim()

            // URL va ortiqcha belgilarni tozalash
            result = result.replace(Regex("""\b[a-z0-9.-]+\.(com|uz|ru|org|net|io|gov|edu)\b""", RegexOption.IGNORE_CASE), "")
            result = result.replace(Regex("""\+\d{1,2}\b"""), "")
            result = result.replace(Regex("\\s+"), " ").trim()
            result
        } catch (e: Throwable) {
            android.util.Log.e("TextSanitizer", "sanitize error", e)
            fixedText
        }
    }

    /**
     * O'zbek kirill alifbosini lotin alifbosiga o'girish.
     * Edge TTS (Madina) faqat lotinni tushungani uchun kerak.
     */
    fun cyrillicToLatinUz(input: String): String {
        var text = input
        // O'zbek kirilliga xos maxsus harflar (birinchi navbatda almashtiriladi)
        text = text.replace("Ў", "O'").replace("ў", "o'")
        text = text.replace("Қ", "Q").replace("қ", "q")
        text = text.replace("Ғ", "G'").replace("ғ", "g'")
        text = text.replace("Ҳ", "H").replace("ҳ", "h")

        // Digraflar
        text = text.replace("Ё", "Yo").replace("ё", "yo")
        text = text.replace("Ю", "Yu").replace("ю", "yu")
        text = text.replace("Я", "Ya").replace("я", "ya")
        text = text.replace("Ч", "Ch").replace("ч", "ch")
        text = text.replace("Ш", "Sh").replace("ш", "sh")
        text = text.replace("Щ", "Shch").replace("щ", "shch")
        text = text.replace("Ж", "J").replace("ж", "j")
        text = text.replace("Ц", "Ts").replace("ц", "ts")

        // Tutuq belgilari (o'zbekchada ishlatilmaydi, o'chiriladi)
        text = text.replace("Ъ", "'").replace("ъ", "'")
        text = text.replace("Ь", "").replace("ь", "")

        // Qolgan oddiy harflar
        text = text.replace("А", "A").replace("а", "a")
        text = text.replace("Б", "B").replace("б", "b")
        text = text.replace("В", "V").replace("в", "v")
        text = text.replace("Г", "G").replace("г", "g")
        text = text.replace("Д", "D").replace("д", "d")
        text = text.replace("Е", "E").replace("е", "e")
        text = text.replace("З", "Z").replace("з", "z")
        text = text.replace("И", "I").replace("и", "i")
        text = text.replace("Й", "Y").replace("й", "y")
        text = text.replace("К", "K").replace("к", "k")
        text = text.replace("Л", "L").replace("л", "l")
        text = text.replace("М", "M").replace("м", "m")
        text = text.replace("Н", "N").replace("н", "n")
        text = text.replace("О", "O").replace("о", "o")
        text = text.replace("П", "P").replace("п", "p")
        text = text.replace("Р", "R").replace("р", "r")
        text = text.replace("С", "S").replace("с", "s")
        text = text.replace("Т", "T").replace("т", "t")
        text = text.replace("У", "U").replace("у", "u")
        text = text.replace("Ф", "F").replace("ф", "f")
        text = text.replace("Х", "X").replace("х", "x")
        text = text.replace("Ы", "I").replace("ы", "i")
        text = text.replace("Э", "E").replace("э", "e")

        return text
    }


    /**
     * Brend nomlarini ovoz tushunadigan fonetik ko'rinishga keltiradi.
     * "Xiaomi" -> "Syaomi", "Chevrolet" -> "Shevrole", "NFC" -> "En-Ef-Si".
     * Rus ovozi uchun kirillcha variant ishlatiladi.
     */
    fun normalizeBrands(input: String, lang: String): String {
        if (input.isEmpty() || lang == "en") return input
        val map = if (lang == "ru") brandRu else brandUz
        val lookup = if (lang == "ru") brandRuLower else brandUzLower
        if (map.isEmpty()) return input
        val pattern = map.keys.sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
        val regex = Regex("(?<![\\p{L}\\p{N}])($pattern)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        return regex.replace(input) { m ->
            lookup[m.value.lowercase()] ?: m.value
        }
    }

    private data class Brand(val aliases: List<String>, val uz: String, val ru: String)

    private val brands = listOf(
        // Telefon va texnika
        Brand(listOf("Xiaomi", "Сяоми"), "Syaomi", "Сяоми"),
        Brand(listOf("Samsung", "Самсунг"), "Samsung", "Самсунг"),
        Brand(listOf("Honor", "Хонор", "Xonor"), "Honor", "Хонор"),
        Brand(listOf("Huawei", "Хуавей", "Xuavey", "Huavey"), "Huavey", "Хуавей"),
        Brand(listOf("Apple", "Эппл", "Eppl"), "Epl", "Эппл"),
        Brand(listOf("iPhone", "Айфон", "Ayfon"), "Ayfon", "Айфон"),
        Brand(listOf("iPad", "Айпад", "Aypad"), "AyPad", "Айпад"),
        Brand(listOf("Google", "Гугл", "Gugl"), "Gugl", "Гугл"),
        Brand(listOf("Microsoft", "Майкрософт", "Maykrosoft"), "Maykrosoft", "Майкрософт"),
        Brand(listOf("Facebook", "Фейсбук", "Feysbuk"), "Feysbuk", "Фейсбук"),
        Brand(listOf("Instagram", "Инстаграм"), "Instagram", "Инстаграм"),
        Brand(listOf("WhatsApp", "Вотсап", "Votsap"), "Votsap", "Вотсап"),
        Brand(listOf("Telegram", "Телеграм"), "Telegram", "Телеграм"),
        Brand(listOf("YouTube", "Ютуб", "Yutub"), "Yutub", "Ютуб"),
        Brand(listOf("TikTok", "ТикТок", "Tik Tok"), "Tik Tok", "Тик Ток"),
        Brand(listOf("Realme", "Реалми", "Realmi"), "Realmi", "Реалми"),
        Brand(listOf("OnePlus", "Ван Плас", "Van Plus"), "Van Plus", "Ван Плас"),
        Brand(listOf("Oppo", "Оппо"), "Oppo", "Оппо"),
        Brand(listOf("Vivo", "Виво"), "Vivo", "Виво"),
        Brand(listOf("Nokia", "Нокиа"), "Nokia", "Нокиа"),
        Brand(listOf("Motorola", "Моторола"), "Motorola", "Моторола"),
        Brand(listOf("Asus", "Асус"), "Asus", "Асус"),
        Brand(listOf("Acer", "Асер"), "Aser", "Асер"),
        Brand(listOf("Lenovo", "Леново"), "Lenovo", "Леново"),
        Brand(listOf("Dell", "Делл"), "Dell", "Делл"),
        Brand(listOf("HP", "Эйч-Пи", "Eych-Pi"), "Eych-Pi", "Эйч-Пи"),
        Brand(listOf("Intel", "Интел"), "Intel", "Интел"),
        Brand(listOf("AMD", "Эй-Эм-Ди", "Ey-Em-Di"), "Ey-Em-Di", "Эй-Эм-Ди"),
        Brand(listOf("Nvidia", "Энвидиа", "Envidia"), "Envidia", "Энвидиа"),
        Brand(listOf("LG", "Эл-Джи", "El-Ji"), "El-Ji", "Эл-Джи"),
        Brand(listOf("Sony", "Сони"), "Soni", "Сони"),
        Brand(listOf("Philips", "Филипс", "Filips"), "Filips", "Филипс"),
        Brand(listOf("Panasonic", "Панасоник", "Panasonik"), "Panasonik", "Панасоник"),
        Brand(listOf("Redmi", "Редми"), "Redmi", "Редми"),
        Brand(listOf("Canon", "Кэнон", "Kenon"), "Kanon", "Кэнон"),
        Brand(listOf("PlayStation", "Плейстейшн", "Pleysteyshn"), "PleySteyshn", "Плейстейшн"),
        Brand(listOf("Xbox", "Эксбокс", "Eksboks"), "Eksboks", "Эксбокс"),
        Brand(listOf("Windows", "Виндовс", "Vindovs"), "Vindovs", "Виндовс"),
        Brand(listOf("Android", "Андроид"), "Android", "Андроид"),
        // Qisqartmalar
        Brand(listOf("NFC", "Эн-Эф-Си", "En-Ef-Si"), "En-Ef-Si", "Эн-Эф-Си"),
        Brand(listOf("USB", "У-Эс-Би", "U-Es-Bi"), "U-Es-Bi", "У-Эс-Би"),
        Brand(listOf("SMS", "Эс-Эм-Эс", "Es-Em-Es"), "Es-Em-Es", "Эс-Эм-Эс"),
        Brand(listOf("GPS", "Джи-Пи-Эс", "Ji-Pi-Es"), "Ji-Pi-Es", "Джи-Пи-Эс"),
        Brand(listOf("LTE", "Эл-Ти-И", "El-Ti-I"), "El-Ti-I", "Эл-Ти-И"),
        Brand(listOf("Wi-Fi", "Вай-Фай", "Vay-Fay", "WiFi"), "Vay-Fay", "Вай-Фай"),
        Brand(listOf("Bluetooth", "Блютуз", "Blutuz", "Blyutuz"), "Blutuz", "Блютуз"),
        Brand(listOf("iOS", "Ай-Оу-Эс", "Ay-Ou-Es"), "Ay-Ou-Es", "Ай-Оу-Эс"),
        // Avtomobil brendlari
        Brand(listOf("Honda", "Хонда", "Xonda"), "Honda", "Хонда"),
        Brand(listOf("Chevrolet", "Шевроле", "Shevrole", "Shevrolet"), "Shevrole", "Шевроле"),
        Brand(listOf("BMW", "БМВ", "BMV", "Be-Em-Ve"), "Be-Em-Ve", "Бэ-Эм-Вэ"),
        Brand(listOf("Mercedes-Benz", "Мерседес-Бенц", "Mersedes-Bens"), "Mersedes-Bens", "Мерседес-Бенц"),
        Brand(listOf("Mercedes", "Мерседес", "Mersedes"), "Mersedes", "Мерседес"),
        Brand(listOf("Toyota", "Тойота"), "Toyota", "Тойота"),
        Brand(listOf("Nissan", "Ниссан"), "Nissan", "Ниссан"),
        Brand(listOf("Hyundai", "Хендай", "Xenday", "Hyunday"), "Hyunday", "Хендай"),
        Brand(listOf("Kia", "Киа"), "Kia", "Киа"),
        Brand(listOf("Volkswagen", "Фольксваген", "Folksvagen"), "Folksvagen", "Фольксваген"),
        Brand(listOf("Audi", "Ауди"), "Audi", "Ауди"),
        Brand(listOf("Porsche", "Порше", "Porshe"), "Porshe", "Порше"),
        Brand(listOf("Lexus", "Лексус"), "Lexus", "Лексус"),
        Brand(listOf("Mazda", "Мазда"), "Mazda", "Мазда"),
        Brand(listOf("Mitsubishi", "Митсубиси", "Mitsubisi"), "Mitsubisi", "Митсубиси"),
        Brand(listOf("Subaru", "Субару"), "Subaru", "Субару"),
        Brand(listOf("Volvo", "Вольво"), "Volvo", "Вольво"),
        Brand(listOf("Land Rover", "Ленд Ровер", "Lend Rover"), "Lend Rover", "Ленд Ровер"),
        Brand(listOf("Range Rover", "Рейндж Ровер", "Reynj Rover"), "Reynj Rover", "Рейндж Ровер"),
        Brand(listOf("Jeep", "Джип", "Jip"), "Jip", "Джип"),
        Brand(listOf("Ford", "Форд"), "Ford", "Форд"),
        Brand(listOf("Tesla", "Тесла"), "Tesla", "Тесла"),
        Brand(listOf("Renault", "Рено", "Reno"), "Reno", "Рено"),
        Brand(listOf("Peugeot", "Пежо", "Pejo"), "Pejo", "Пежо"),
        Brand(listOf("Skoda", "Шкода", "Shkoda"), "Shkoda", "Шкода"),
        Brand(listOf("Opel", "Опель"), "Opel", "Опель"),
        Brand(listOf("Fiat", "Фиат"), "Fiat", "Фиат"),
        Brand(listOf("Citroen", "Ситроен", "Sitroen"), "Sitroen", "Ситроен"),
        Brand(listOf("Cadillac", "Кадиллак", "Kadillak"), "Kadillak", "Кадиллак"),
        Brand(listOf("Dodge", "Додж", "Doj"), "Doj", "Додж"),
        // Boshqa mashhur brendlar
        Brand(listOf("Coca-Cola", "Кока-Кола", "Koka-Kola"), "Koka-Kola", "Кока-Кола"),
        Brand(listOf("Pepsi", "Пепси"), "Pepsi", "Пепси"),
        Brand(listOf("McDonald's", "McDonald’s", "Макдоналдс", "MakDonalds"), "MakDonalds", "Макдоналдс"),
        Brand(listOf("Nike", "Найк", "Nayk"), "Nayk", "Найк"),
        Brand(listOf("Adidas", "Адидас"), "Adidas", "Адидас"),
        Brand(listOf("Puma", "Пума"), "Puma", "Пума"),
        Brand(listOf("Starbucks", "Старбакс", "Starbaks"), "Starbaks", "Старбакс"),
        Brand(listOf("Boeing", "Боинг", "Boing"), "Boing", "Боинг"),
        Brand(listOf("Rolex", "Ролекс", "Roleks"), "Roleks", "Ролекс"),
        Brand(listOf("Gucci", "Гуччи", "Guchchi"), "Guchi", "Гуччи"),
        Brand(listOf("Zara", "Зара"), "Zara", "Зара"),
        Brand(listOf("IKEA", "Икеа", "Ikeya"), "Ikeya", "Икеа")
    )

    private fun buildBrandMap(ru: Boolean): Map<String, String> = brands.flatMap { b ->
        val target = if (ru) b.ru else b.uz
        b.aliases.map { it to target }
    }.toMap()

    private val brandUz = buildBrandMap(false)
    private val brandRu = buildBrandMap(true)
    private val brandUzLower = brandUz.mapKeys { it.key.lowercase() }
    private val brandRuLower = brandRu.mapKeys { it.key.lowercase() }


    /**
     * "1-variant" -> "birinchi variant", "2-sinf" -> "ikkinchi sinf"
     * lang: "uz" yoki "ru"
     */
    fun convertOrdinals(input: String, lang: String): String {
        val uzMap = mapOf(
            "1" to "birinchi", "2" to "ikkinchi", "3" to "uchinchi",
            "4" to "to'rtinchi", "5" to "beshinchi", "6" to "oltinchi",
            "7" to "yettinchi", "8" to "sakkizinchi", "9" to "to'qqizinchi",
            "10" to "o'ninchi", "11" to "o'n birinchi", "12" to "o'n ikkinchi",
            "13" to "o'n uchinchi", "14" to "o'n to'rtinchi", "15" to "o'n beshinchi",
            "16" to "o'n oltinchi", "17" to "o'n yettinchi", "18" to "o'n sakkizinchi",
            "19" to "o'n to'qqizinchi", "20" to "yigirmanchi"
        )
        val ruMap = mapOf(
            "1" to "первый", "2" to "второй", "3" to "третий",
            "4" to "четвёртый", "5" to "пятый", "6" to "шестой",
            "7" to "седьмой", "8" to "восьмой", "9" to "девятый",
            "10" to "десятый", "11" to "одиннадцатый", "12" to "двенадцатый",
            "13" to "тринадцатый", "14" to "четырнадцатый", "15" to "пятнадцатый",
            "16" to "шестнадцатый", "17" to "семнадцатый", "18" to "восемнадцатый",
            "19" to "девятнадцатый", "20" to "двадцатый"
        )
        val enMap = mapOf(
            "1" to "first", "2" to "second", "3" to "third",
            "4" to "fourth", "5" to "fifth", "6" to "sixth",
            "7" to "seventh", "8" to "eighth", "9" to "ninth",
            "10" to "tenth", "11" to "eleventh", "12" to "twelfth",
            "13" to "thirteenth", "14" to "fourteenth", "15" to "fifteenth",
            "16" to "sixteenth", "17" to "seventeenth", "18" to "eighteenth",
            "19" to "nineteenth", "20" to "twentieth"
        )
        val map = when (lang) { "ru" -> ruMap; "en" -> enMap; else -> uzMap }
        val suffix = when (lang) { "ru" -> "-й"; "en" -> "th"; else -> "-inchi" }

        val whitelist = "sinf|variant|bob|qism|bet|sahifa|dars|mavzu|misol|masala|sinif|" +
                        "класс|вариант|глава|часть|страница|урок|пример|" +
                        "class|grade|chapter|part|page|lesson|example"
        var result = Regex("""\b(\d{1,3})[-.\s]*($whitelist)\b""", RegexOption.IGNORE_CASE).replace(input) { m ->
            val num = m.groupValues[1]
            val word = m.groupValues[2]
            // "0" — tartib soni emas, oddiy raqam ("nol"). Hech qachon "inchi" emas.
            val ord = if (num.all { it == '0' }) "nol" else (map[num] ?: "$num$suffix")
            "$ord $word"
        }

        // Faqat mustaqil 1-3 xonali sonlarni tekshiramiz (boshqa sonlarning bo'lagi emasligiga ishonch hosil qilamiz)
        result = Regex("""(?<!\d\s)\b(\d{1,3})[-.\s]+(\p{L}+)\b""", RegexOption.IGNORE_CASE).replace(result) { m ->
            val num = m.groupValues[1]
            val word = m.groupValues[2]
            val cleanWord = word.lowercase().replace(Regex("[^a-zа-я]"), "")
            
            // Valyuta va o'lchov birliklarining ertaga qarab tekshirish (сум, сумов, рублей, долларов)
            val skipStems = listOf(
                "so", "som", "sum", "сум", "сўм", "руб", "доллар", "долл", "dollar", "dollars", "usd", "eur",
                "евро", "euro", "тенге", "gb", "гб", "mb", "мб", "mp", "мп", "mah", "мач", "hz", "гц"
            )
            
            if (skipStems.any { cleanWord.startsWith(it) }) {
                m.value // Valyuta bo'lsa, hech narsa qo'shmaymiz
            } else {
                // "0" — tartib soni emas, oddiy raqam ("nol"). Hech qachon "inchi" emas.
                val ord = if (num.all { it == '0' }) "nol" else (map[num] ?: "$num$suffix")
                "$ord $word"
            }
        }

        result = Regex("""(?<=^|[.!?]\s)(\d{1,3})[.)]\s""").replace(result) { m ->
            val num = m.groupValues[1]
            // "0" — tartib soni emas, oddiy raqam ("nol"). Hech qachon "inchi" emas.
            val ord = if (num.all { it == '0' }) "nol" else (map[num] ?: "$num$suffix")
            "$ord. "
        }

        // OCR xatolari tuzatish endi sanitize() da, eng boshida bajariladi.
        // Bu yerda takrorlash kerak emas — aks holda ikki marta ishlaydi.

        return result
    }


    /** Raqamlarni so'zga aylantirish: 0 -> nol, 5 -> besh, 100 -> bir yuz */
    fun convertDigits(input: String, lang: String): String {
        // 1. Raqamlar orasidagi bo'shliqlarni olib tashlash (16 500 000 -> 16500000)
        val normalized = input.replace(Regex("(?<=\\d)\\s+(?=\\d)"), "")
        
        return Regex("""\b\d+\b""").replace(normalized) { m ->
            val numStr = m.value
            val num = numStr.toLongOrNull() ?: return@replace numStr
            if (numStr.length > 1 && numStr.startsWith("0")) {
                // Boshidagi nollarni saqlash: "007" -> "nol nol yetti"
                numStr.map { d -> numToWord(d.digitToInt().toLong(), lang) }.joinToString(" ")
            } else if (numStr.length > 9) {
                // Uzun raqam (telefon, ID) -> raqamma-raqam
                numStr.map { d -> numToWord(d.digitToInt().toLong(), lang) }.joinToString(" ")
            } else {
                numToWord(num, lang)
            }
        }
    }

    private fun numToWord(n: Long, lang: String): String = when (lang) {
        "ru" -> numToRu(n)
        "en" -> numToEn(n)
        else -> numToUz(n)
    }

    private fun numToUz(n: Long): String {
        // Bu ovoz (Madina/Sardor) LOTIN ovozi. Kirillcha "нол" yozilsa, ovoz
        // uni buzuq o'qiydi. Shuning uchun lotin yozuvida beramiz.
        if (n == 0L) return "nol"
        if (n < 0) return "minus ${numToUz(-n)}"
        val ones = arrayOf("", "bir", "ikki", "uch", "to'rt", "besh", "olti", "yetti", "sakkiz", "to'qqiz")
        val tens = arrayOf("", "o'n", "yigirma", "o'ttiz", "qirq", "ellik", "oltmish", "yetmish", "sakson", "to'qson")
        return when {
            n < 10 -> ones[n.toInt()]
            n < 100 -> {
                val t = (n / 10).toInt(); val o = (n % 10).toInt()
                if (o == 0) tens[t] else "${tens[t]} ${ones[o]}"
            }
            n < 1000 -> {
                val h = (n / 100).toInt(); val rest = n % 100
                // "yuz" (100), "ikki yuz" (200), "bir yuz bir" (101)
                val hStr = if (h == 1 && rest == 0L) "yuz" else "${ones[h]} yuz"
                if (rest == 0L) hStr else "$hStr ${numToUz(rest)}"
            }
            n < 1_000_000 -> {
                val th = n / 1000; val rest = n % 1000
                // "ming" (1000), "ikki ming" (2000), "bir ming yuz" (1100)
                val thStr = if (th == 1L && rest == 0L) "ming" else "${numToUz(th)} ming"
                if (rest == 0L) thStr else "$thStr ${numToUz(rest)}"
            }
            n < 1_000_000_000L -> {
                val m = n / 1_000_000L; val rest = n % 1_000_000L
                val mStr = "${numToUz(m)} million"
                if (rest == 0L) mStr else "$mStr ${numToUz(rest)}"
            }
            else -> n.toString()
        }
    }

    private fun numToRu(n: Long): String = numToRuBase(n, feminine = false)

    // Thousand needs feminine 1/2 ("одна тысяча", "две тысячи").
    private fun numToRuFem(n: Long): String = numToRuBase(n, feminine = true)

    private fun numToRuBase(n: Long, feminine: Boolean): String {
        if (n == 0L) return "ноль"
        if (n < 0) return "минус ${numToRuBase(-n, feminine)}"
        val ones = if (feminine)
            arrayOf("", "одна", "две", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять",
                "десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать", "пятнадцать",
                "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать")
        else
            arrayOf("", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять",
                "десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать", "пятнадцать",
                "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать")
        val tens = arrayOf("", "", "двадцать", "тридцать", "сорок", "пятьдесят", "шестьдесят",
            "семьдесят", "восемьдесят", "девяносто")
        val hundreds = arrayOf("", "сто", "двести", "триста", "четыреста", "пятьсот",
            "шестьсот", "семьсот", "восемьсот", "девятьсот")
        return when {
            n < 20 -> ones[n.toInt()]
            n < 100 -> {
                val t = (n / 10).toInt(); val o = (n % 10).toInt()
                if (o == 0) tens[t] else "${tens[t]} ${ones[o]}"
            }
            n < 1000 -> {
                val h = (n / 100).toInt(); val rest = n % 100
                val hStr = hundreds[h]
                if (rest == 0L) hStr else "$hStr ${numToRuBase(rest, feminine)}"
            }
            n < 1_000_000 -> {
                val th = n / 1000; val rest = n % 1000
                val thWord = when {
                    th % 10 == 1L && th % 100 != 11L -> "тысяча"
                    th % 10 in 2..4 && th % 100 !in 12..14 -> "тысячи"
                    else -> "тысяч"
                }
                val thNum = numToRuFem(th)
                val thStr = if (th == 1L && rest == 0L) "тысяча" else "$thNum $thWord"
                if (rest == 0L) thStr else "$thStr ${numToRu(rest)}"
            }
            n < 1_000_000_000L -> {
                val m = n / 1_000_000L; val rest = n % 1_000_000L
                val mWord = when {
                    m % 10 == 1L && m % 100 != 11L -> "миллион"
                    m % 10 in 2..4 && m % 100 !in 12..14 -> "миллиона"
                    else -> "миллионов"
                }
                val mStr = if (m == 1L && rest == 0L) "миллион" else "${numToRu(m)} $mWord"
                if (rest == 0L) mStr else "$mStr ${numToRu(rest)}"
            }
            else -> n.toString()
        }
    }

    private fun numToEn(n: Long): String {
        if (n == 0L) return "zero"
        if (n < 0) return "minus ${numToEn(-n)}"
        val ones = arrayOf("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen",
            "sixteen", "seventeen", "eighteen", "nineteen")
        val tens = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty",
            "seventy", "eighty", "ninety")
        return when {
            n < 20 -> ones[n.toInt()]
            n < 100 -> {
                val t = (n / 10).toInt(); val o = (n % 10).toInt()
                if (o == 0) tens[t] else "${tens[t]}-${ones[o]}"
            }
            n < 1000 -> {
                val h = (n / 100).toInt(); val rest = n % 100
                val hStr = "${ones[h]} hundred"
                if (rest == 0L) hStr else "$hStr ${numToEn(rest)}"
            }
            n < 1_000_000 -> {
                val th = n / 1000; val rest = n % 1000
                val thStr = "${numToEn(th)} thousand"
                if (rest == 0L) thStr else "$thStr ${numToEn(rest)}"
            }
            else -> n.toString()
        }
    }

}
