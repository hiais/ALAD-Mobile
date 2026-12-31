package com.alad.app.presentation.main

val supportedLanguages = listOf(
    "af" to "🇿🇦 Afrikaans", "sq" to "🇦🇱 Albanian", "am" to "🇪🇹 Amharic", "ar" to "🇸🇦 Arabic",
    "hy" to "🇦🇲 Armenian", "az" to "🇦🇿 Azerbaijani", "eu" to "🇪🇸 Basque", "be" to "🇧🇾 Belarusian",
    "bn" to "🇧🇩 Bengali", "bs" to "🇧🇦 Bosnian", "bg" to "🇧🇬 Bulgarian", "my" to "🇲🇲 Burmese",
    "ca" to "🇪🇸 Catalan", "ceb" to "🇵🇭 Cebuano", "ny" to "🇲🇼 Chichewa", "zh" to "🇨🇳 Chinese",
    "co" to "🇫🇷 Corsican", "hr" to "🇭🇷 Croatian", "cs" to "🇨🇿 Czech", "da" to "🇩🇰 Danish",
    "nl" to "🇳🇱 Dutch", "en" to "🇺🇸 English", "eo" to "🌍 Esperanto", "et" to "🇪🇪 Estonian",
    "tl" to "🇵🇭 Filipino", "fi" to "🇫🇮 Finnish", "fr" to "🇫🇷 French", "gl" to "🇪🇸 Galician",
    "ka" to "🇬🇪 Georgian", "de" to "🇩🇪 German", "el" to "🇬🇷 Greek", "gu" to "🇮🇳 Gujarati",
    "ht" to "🇭🇹 Haitian Creole", "ha" to "🇳🇬 Hausa", "haw" to "🇺🇸 Hawaiian", "iw" to "🇮🇱 Hebrew",
    "hi" to "🇮🇳 Hindi", "hmn" to "🇱🇦 Hmong", "hu" to "🇭🇺 Hungarian", "is" to "🇮🇸 Icelandic",
    "ig" to "🇳🇬 Igbo", "id" to "🇮🇩 Indonesian", "ga" to "🇮🇪 Irish", "it" to "🇮🇹 Italian",
    "ja" to "🇯🇵 Japanese", "jw" to "🇮🇩 Javanese", "kn" to "🇮🇳 Kannada", "kk" to "🇰🇿 Kazakh",
    "km" to "🇰🇭 Khmer", "rw" to "🇷🇼 Kinyarwanda", "ko" to "🇰🇷 Korean", "ku" to "🇹🇯 Kurdish",
    "ky" to "🇰🇬 Kyrgyz", "lo" to "🇱🇦 Lao", "la" to "🇻🇦 Latin", "lv" to "🇱🇻 Latvian",
    "lt" to "🇱🇹 Lithuanian", "lb" to "🇱🇺 Luxembourgish", "mk" to "🇲🇰 Macedonian", "mg" to "🇲🇬 Malagasy",
    "ms" to "🇲🇾 Malay", "ml" to "🇮🇳 Malayalam", "mt" to "🇲🇹 Maltese", "mi" to "🇳🇿 Maori",
    "mr" to "🇮🇳 Marathi", "mn" to "🇲🇳 Mongolian", "ne" to "🇳🇵 Nepali", "no" to "🇳🇴 Norwegian",
    "or" to "🇮🇳 Odia", "ps" to "🇦🇫 Pashto", "fa" to "🇮🇷 Persian", "pl" to "🇵🇱 Polish",
    "pt" to "🇵🇹 Portuguese", "pa" to "🇮🇳 Punjabi", "ro" to "🇷🇴 Romanian", "ru" to "🇷🇺 Russian",
    "sm" to "🇼🇸 Samoan", "gd" to "🏴󠁧󠁢󠁳󠁣󠁴󠁿 Scots Gaelic", "sr" to "🇷🇸 Serbian",
    "sn" to "🇿🇼 Shona", "sd" to "🇵🇰 Sindhi", "si" to "🇱🇰 Sinhala", "sk" to "🇸🇰 Slovak",
    "sl" to "🇸🇮 Slovenian", "so" to "🇸🇴 Somali", "st" to "🇿🇦 Southern Sotho", "es" to "🇪🇸 Spanish",
    "su" to "🇮🇩 Sundanese", "sw" to "🇹🇿 Swahili", "sv" to "🇸🇪 Swedish", "tg" to "🇹🇯 Tajik",
    "ta" to "🇮🇳 Tamil", "tt" to "🇷🇺 Tatar", "te" to "🇮🇳 Telugu", "th" to "🇹🇭 Thai",
    "tr" to "🇹🇷 Turkish", "tk" to "🇹🇲 Turkmen", "uk" to "🇺🇦 Ukrainian", "ur" to "🇵🇰 Urdu",
    "ug" to "🇨🇳 Uyghur", "uz" to "🇺🇿 Uzbek", "vi" to "🇻🇳 Vietnamese", "cy" to "🏴󠁧󠁢󠁷󠁬󠁳󠁿 Welsh",
    "xh" to "🇿🇦 Xhosa", "yi" to "🇮🇱 Yiddish", "yo" to "🇳🇬 Yoruba", "zu" to "🇿🇦 Zulu"
)

val supportedLanguagesByCode: Map<String, String> = supportedLanguages.toMap()

/**
 * Native search aliases so Chinese / Persian / Arabic / Japanese / Korean / European users
 * can find languages in their own script as well as English and ISO codes.
 */
val languageSearchAliases: Map<String, String> = mapOf(
    "zh" to "中文 汉语 普通话 简体 繁体 粤语 zhongwen putonghua mandarin cantonese",
    "en" to "英语 英文 English 美式 英式",
    "fa" to "فارسی 波斯语 farsi persian iranian",
    "ar" to "العربية عربي 阿拉伯语 arabic",
    "ja" to "日本語 日语 日文 nihongo japanese",
    "ko" to "한국어 韩语 韩文 hangul korean",
    "es" to "español 西班牙语 spanish",
    "fr" to "français 法语 french",
    "de" to "deutsch 德语 german",
    "ru" to "русский 俄语 russian",
    "pt" to "português 葡萄牙语 portuguese",
    "it" to "italiano 意大利语 italian",
    "tr" to "türkçe 土耳其语 turkish",
    "vi" to "tiếng việt 越南语 vietnamese",
    "th" to "ไทย 泰语 thai",
    "hi" to "हिन्दी 印地语 hindi",
    "id" to "bahasa indonesia 印尼语 indonesian",
    "uk" to "українська 乌克兰语 ukrainian",
    "pl" to "polski 波兰语 polish",
    "nl" to "nederlands 荷兰语 dutch"
)

val quickLanguageCodes = listOf("zh", "en", "fa", "ar", "ja", "ko")

data class DialectOption(
    val code: String,
    val displayName: String,
    val promptInstruction: String
)

// Unicode RLI (\u2067) ... PDI (\u2069) prevents RTL parenthesis mirroring in mixed LTR/RTL strings.
val supportedDialects: Map<String, List<DialectOption>> = mapOf(
    "zh" to listOf(
        DialectOption("zh-CN", "🇨🇳 普通话 · 简体中文", "Speak in natural Standard Mandarin Chinese (Putonghua) and write Simplified Chinese subtitles"),
        DialectOption("zh-TW", "🇹🇼 台灣國語 · 繁體中文", "Speak in natural Taiwanese Mandarin phrasing and write Traditional Chinese subtitles"),
        DialectOption("zh-HK", "🇭🇰 粵語 · Cantonese", "Speak and translate in natural Hong Kong Cantonese (粵語)")
    ),
    "ar" to listOf(
        DialectOption("ar-STANDARD", "🌍 Modern Standard · \u2067فصحی\u2069", "Speak in clear Modern Standard Arabic (Fusha)"),
        DialectOption("ar-EG", "🇪🇬 Egyptian · \u2067مصری\u2069", "Speak and translate using everyday Egyptian Arabic dialect (Masri) and local idioms"),
        DialectOption("ar-SA", "🇸🇦 Gulf / Saudi · \u2067خلیجی / سعودی\u2069", "Speak and translate using Gulf / Saudi Arabian dialect (Khaliji)"),
        DialectOption("ar-MA", "🇲🇦 Moroccan · \u2067مراکشی / داریجة\u2069", "Speak and translate using Moroccan Arabic (Darija)"),
        DialectOption("ar-DZ", "🇩🇿 Algerian · \u2067الجزایری\u2069", "Speak and translate using Algerian Arabic dialect (Derja)"),
        DialectOption("ar-SY", "🇸🇾 Levantine · \u2067شامی\u2069", "Speak and translate using natural Levantine Arabic dialect (Shami/Syrian/Lebanese)")
    ),
    "en" to listOf(
        DialectOption("en-US", "🇺🇸 American", "Speak in natural General American English pronunciation and vocabulary"),
        DialectOption("en-GB", "🇬🇧 British", "Speak in British English (Received Pronunciation)"),
        DialectOption("en-AU", "🇦🇺 Australian", "Speak in natural Australian English accent and terminology"),
        DialectOption("en-IN", "🇮🇳 Indian", "Speak in clear Indian English accent")
    ),
    "es" to listOf(
        DialectOption("es-419", "🌎 Latin American", "Speak in neutral Latin American Spanish (Español neutro)"),
        DialectOption("es-ES", "🇪🇸 Spain · Castilian", "Speak in Castilian Spanish with Spain pronunciation (distinción)"),
        DialectOption("es-MX", "🇲🇽 Mexican", "Speak in natural Mexican Spanish dialect and vocabulary"),
        DialectOption("es-AR", "🇦🇷 Argentine", "Speak in Argentine Rioplatense Spanish with voseo")
    ),
    "fa" to listOf(
        DialectOption("fa-IR", "🇮🇷 Standard Persian · \u2067تهرانی معیار\u2069", "Speak in standard, natural conversational Iranian Persian (Tehran standard)"),
        DialectOption("fa-AF", "🇦🇫 Dari · \u2067دری افغانستان\u2069", "Speak in authentic Dari Persian dialect (Afghan Persian)"),
        DialectOption("tg-TJ", "🇹🇯 Tajiki · \u2067تاجیکی\u2069", "Speak in Tajiki Persian phrasing")
    ),
    "fr" to listOf(
        DialectOption("fr-FR", "🇫🇷 France · Standard", "Speak in standard metropolitan French pronunciation"),
        DialectOption("fr-CA", "🇨🇦 Canadian · Québécois", "Speak in Quebec Canadian French accent and vocabulary")
    ),
    "pt" to listOf(
        DialectOption("pt-BR", "🇧🇷 Brazilian", "Speak in natural Brazilian Portuguese (Português do Brasil)"),
        DialectOption("pt-PT", "🇵🇹 European", "Speak in European Portuguese (Português de Portugal)")
    ),
    "de" to listOf(
        DialectOption("de-DE", "🇩🇪 Standard German", "Speak in Standard German (Hochdeutsch)"),
        DialectOption("de-AT", "🇦🇹 Austrian", "Speak in Austrian German phrasing")
    )
)
