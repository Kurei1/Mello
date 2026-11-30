package com.mealbooker.app.data.pref

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.mealbooker.app.Localization
import com.mealbooker.app.actions.MealKind

/**
 * Display-only formatter for data extracted from PROGRES (restaurant names, directorates,
 * meal names, and day/month names). Allows users to independently choose AR / EN / FR for
 * each of the 3 PROGRES data categories without changing Mello's app language or LTR/RTL layout,
 * while keeping raw PROGRES strings intact internally for reliable accessibility matching.
 */
object ProgresDataFormatter {

    /** Bumped whenever any of the 3 PROGRES display languages changes so all tabs recompose instantly. */
    var version by mutableIntStateOf(0)
        private set

    fun notifyChanged() {
        version++
    }

    private fun hasArabic(text: String): Boolean = text.any { it in '\u0600'..'\u06FF' }

    fun mealKindOf(rawMeal: String): MealKind {
        val m = rawMeal.lowercase()
        return when {
            m.contains("فطور") || m.contains("breakfast") || m.contains("petit") -> MealKind.BREAKFAST
            m.contains("عشاء") || m.contains("dinner") || m.contains("dîner") || m.contains("diner") -> MealKind.DINNER
            else -> MealKind.LUNCH
        }
    }

    fun formatMeal(meal: MealKind, targetLang: String): String = when (targetLang) {
        "ar" -> when (meal) {
            MealKind.BREAKFAST -> "فطور الصباح"
            MealKind.LUNCH -> "الغداء"
            MealKind.DINNER -> "العشاء"
        }
        "fr" -> when (meal) {
            MealKind.BREAKFAST -> "Petit-déjeuner"
            MealKind.LUNCH -> "Déjeuner"
            MealKind.DINNER -> "Dîner"
        }
        else -> when (meal) {
            MealKind.BREAKFAST -> "Breakfast"
            MealKind.LUNCH -> "Lunch"
            MealKind.DINNER -> "Dinner"
        }
    }

    fun formatMeal(rawMeal: String, targetLang: String): String {
        if (rawMeal.isBlank()) return rawMeal
        return formatMeal(mealKindOf(rawMeal), targetLang)
    }

    fun formatDayName(dayOfWeek1Sun: Int, targetLang: String): String {
        val s = Localization.getStrings(targetLang)
        return s.days.getOrElse((dayOfWeek1Sun - 1).coerceIn(0, 6)) { "" }
    }

    fun formatDayShort(dayOfWeek1Sun: Int, targetLang: String): String {
        val s = Localization.getStrings(targetLang)
        return s.daysShort.getOrElse((dayOfWeek1Sun - 1).coerceIn(0, 6)) { "" }
    }

    fun formatMonthName(month1Based: Int, targetLang: String): String {
        val s = Localization.getStrings(targetLang)
        return s.months.getOrElse((month1Based - 1).coerceIn(0, 11)) { "" }
    }

    fun formatFullDate(dayOfWeek1Sun: Int, dayOfMonth: Int, month1Based: Int, targetLang: String): String {
        val dName = formatDayName(dayOfWeek1Sun, targetLang)
        val mName = formatMonthName(month1Based, targetLang)
        return if (dName.isNotBlank() && mName.isNotBlank()) "$dName $dayOfMonth $mName" else "$dayOfMonth/$month1Based"
    }

    // Phrase pairs ordered longest-first for clean Algerian university dining hall & residence translation
    private data class TermTriple(val ar: List<String>, val en: String, val fr: String)

    private val TERMS = listOf(
        TermTriple(
            ar = listOf("مديرية الخدمات الجامعية", "مديريه الخدمات الجامعيه"),
            en = "Directorate of University Services",
            fr = "Direction des œuvres universitaires"
        ),
        TermTriple(
            ar = listOf("الإقامة الجامعية", "الاقامة الجامعية", "الاقامه الجامعيه", "إقامة جامعية", "اقامة جامعية"),
            en = "University Residence",
            fr = "Résidence universitaire"
        ),
        TermTriple(
            ar = listOf("المطعم الجامعي المركزي", "مطعم جامعي مركزي"),
            en = "Central University Restaurant",
            fr = "Restaurant universitaire central"
        ),
        TermTriple(
            ar = listOf("المطعم المركزي", "مطعم مركزي"),
            en = "Central Restaurant",
            fr = "Restaurant central"
        ),
        TermTriple(
            ar = listOf("المطعم الجامعي", "مطعم جامعي"),
            en = "University Restaurant",
            fr = "Restaurant universitaire"
        ),
        TermTriple(
            ar = listOf("المجمع الجامعي", "مجمع جامعي"),
            en = "University Complex",
            fr = "Complexe universitaire"
        ),
        TermTriple(
            ar = listOf("الحي الجامعي", "حي جامعي"),
            en = "University Campus",
            fr = "Cité universitaire"
        ),
        TermTriple(
            ar = listOf("القطب الجامعي", "قطب جامعي"),
            en = "University Pole",
            fr = "Pôle universitaire"
        ),
        TermTriple(
            ar = listOf("المركز الجامعي", "مركز جامعي"),
            en = "University Center",
            fr = "Centre universitaire"
        ),
        TermTriple(
            ar = listOf("الخدمات الجامعية"),
            en = "University Services",
            fr = "Œuvres universitaires"
        ),
        TermTriple(
            ar = listOf("للذكور", "ذكور"),
            en = "Men",
            fr = "Garçons"
        ),
        TermTriple(
            ar = listOf("للإناث", "للبنات", "إناث", "اناث", "بنات"),
            en = "Women",
            fr = "Filles"
        ),
        TermTriple(
            ar = listOf("المطعم", "مطعم"),
            en = "Restaurant",
            fr = "Restaurant"
        ),
        TermTriple(
            ar = listOf("الإقامة", "الاقامة", "إقامة", "اقامة"),
            en = "Residence",
            fr = "Résidence"
        ),
        TermTriple(
            ar = listOf("الجامعة", "جامعة"),
            en = "University",
            fr = "Université"
        ),
        TermTriple(
            ar = listOf("كلية"),
            en = "Faculty",
            fr = "Faculté"
        ),
        TermTriple(
            ar = listOf("معهد"),
            en = "Institute",
            fr = "Institut"
        ),
        TermTriple(
            ar = listOf("سرير"),
            en = "Beds",
            fr = "Lits"
        ),
        TermTriple(
            ar = listOf("رقم"),
            en = "No.",
            fr = "N°"
        ),
        TermTriple(
            ar = listOf("الشهيد"),
            en = "Chahid",
            fr = "Chahid"
        ),
        TermTriple(
            ar = listOf("المجاهد"),
            en = "Moudjahid",
            fr = "Moudjahid"
        ),
        TermTriple(
            ar = listOf("وسط"),
            en = "Center",
            fr = "Centre"
        ),
        TermTriple(
            ar = listOf("الشرق", "شرق"),
            en = "East",
            fr = "Est"
        ),
        TermTriple(
            ar = listOf("الغرب", "غرب"),
            en = "West",
            fr = "Ouest"
        ),
        TermTriple(
            ar = listOf("الشمال", "شمال"),
            en = "North",
            fr = "Nord"
        ),
        TermTriple(
            ar = listOf("الجنوب", "جنوب"),
            en = "South",
            fr = "Sud"
        ),
        TermTriple(
            ar = listOf("الجديدة", "الجديد", "جديدة", "جديد"),
            en = "New",
            fr = "Nouvelle"
        ),
        // Common Algerian university cities & campuses
        TermTriple(ar = listOf("عين الباي"), en = "Ain El Bey", fr = "Ain El Bey"),
        TermTriple(ar = listOf("علي منجلي"), en = "Ali Mendjeli", fr = "Ali Mendjeli"),
        TermTriple(ar = listOf("زرزاوة", "زرزاة", "زرزرة", "زرزور"), en = "Zarzara", fr = "Zarzara"),
        TermTriple(ar = listOf("الخروب", "خروب"), en = "El Khroub", fr = "El Khroub"),
        TermTriple(ar = listOf("قسنطينة"), en = "Constantine", fr = "Constantine"),
        TermTriple(ar = listOf("الجزائر"), en = "Algiers", fr = "Alger"),
        TermTriple(ar = listOf("وهران"), en = "Oran", fr = "Oran"),
        TermTriple(ar = listOf("عنابة"), en = "Annaba", fr = "Annaba"),
        TermTriple(ar = listOf("سطيف"), en = "Setif", fr = "Sétif"),
        TermTriple(ar = listOf("بجاية"), en = "Bejaia", fr = "Béjaïa"),
        TermTriple(ar = listOf("تلمسان"), en = "Tlemcen", fr = "Tlemcen"),
        TermTriple(ar = listOf("باتنة"), en = "Batna", fr = "Batna"),
        TermTriple(ar = listOf("البليدة"), en = "Blida", fr = "Blida"),
        TermTriple(ar = listOf("بومرداس"), en = "Boumerdes", fr = "Boumerdès"),
        TermTriple(ar = listOf("تيزي وزو"), en = "Tizi Ouzou", fr = "Tizi Ouzou"),
        TermTriple(ar = listOf("سكيكدة"), en = "Skikda", fr = "Skikda"),
        TermTriple(ar = listOf("جيجل"), en = "Jijel", fr = "Jijel"),
        TermTriple(ar = listOf("برج بوعريريج"), en = "Bordj Bou Arreridj", fr = "Bordj Bou Arréridj"),
        TermTriple(ar = listOf("المسيلة", "مسيلة"), en = "M'Sila", fr = "M'Sila"),
        TermTriple(ar = listOf("بسكرة"), en = "Biskra", fr = "Biskra"),
        TermTriple(ar = listOf("ورقلة"), en = "Ouargla", fr = "Ouargla"),
        TermTriple(ar = listOf("سيدي بلعباس"), en = "Sidi Bel Abbes", fr = "Sidi Bel Abbès"),
        TermTriple(ar = listOf("باب الزوار"), en = "Bab Ezzouar", fr = "Bab Ezzouar"),
        TermTriple(ar = listOf("بن عكنون"), en = "Ben Aknoun", fr = "Ben Aknoun"),
        TermTriple(ar = listOf("بوزريعة"), en = "Bouzareah", fr = "Bouzaréah"),
        TermTriple(ar = listOf("الحراش"), en = "El Harrach", fr = "El Harrach"),
        TermTriple(ar = listOf("قالمة"), en = "Guelma", fr = "Guelma"),
        TermTriple(ar = listOf("ميلة"), en = "Mila", fr = "Mila"),
        TermTriple(ar = listOf("أم البواقي", "ام البواقي"), en = "Oum El Bouaghi", fr = "Oum El Bouaghi"),
        TermTriple(ar = listOf("تبسة"), en = "Tebessa", fr = "Tébessa"),
        TermTriple(ar = listOf("خنشلة"), en = "Khenchela", fr = "Khenchela"),
        TermTriple(ar = listOf("سوق أهراس", "سوق اهراس"), en = "Souk Ahras", fr = "Souk Ahras"),
        TermTriple(ar = listOf("الطارف"), en = "El Tarf", fr = "El Tarf"),
        TermTriple(ar = listOf("البويرة"), en = "Bouira", fr = "Bouira"),
        TermTriple(ar = listOf("المدية"), en = "Medea", fr = "Médéa"),
        TermTriple(ar = listOf("تيبازة"), en = "Tipaza", fr = "Tipaza"),
        TermTriple(ar = listOf("مستغانم"), en = "Mostaganem", fr = "Mostaganem"),
        TermTriple(ar = listOf("الشلف"), en = "Chlef", fr = "Chlef"),
        TermTriple(ar = listOf("تيارت"), en = "Tiaret", fr = "Tiaret"),
        TermTriple(ar = listOf("الجلفة"), en = "Djelfa", fr = "Djelfa"),
        TermTriple(ar = listOf("الأغواط", "الاغواط"), en = "Laghouat", fr = "Laghouat"),
        TermTriple(ar = listOf("الوادي"), en = "El Oued", fr = "El Oued"),
        TermTriple(ar = listOf("غرداية"), en = "Ghardaia", fr = "Ghardaïa"),
        TermTriple(ar = listOf("بشار"), en = "Bechar", fr = "Béchar"),
        TermTriple(ar = listOf("أدرار", "ادرار"), en = "Adrar", fr = "Adrar")
    )

    fun formatRestaurantOrDirectorate(raw: String, targetLang: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return trimmed

        val sourceIsArabic = hasArabic(trimmed)
        if (targetLang == "ar" && sourceIsArabic) return trimmed

        var out = trimmed
        if (targetLang == "ar") {
            // Translate FR/EN terms to AR
            for (term in TERMS) {
                val arMain = term.ar.first()
                out = out.replace(term.fr, arMain, ignoreCase = true)
                out = out.replace(term.en, arMain, ignoreCase = true)
            }
            return out.replace(Regex("\\s+"), " ").trim()
        }

        // Target is EN or FR
        for (term in TERMS) {
            val replacement = if (targetLang == "fr") term.fr else term.en
            if (sourceIsArabic) {
                for (arVariant in term.ar) {
                    if (out.contains(arVariant)) {
                        out = out.replace(arVariant, " $replacement ")
                    }
                }
            } else {
                val other = if (targetLang == "fr") term.en else term.fr
                out = out.replace(other, replacement, ignoreCase = true)
            }
        }

        // Convert any remaining Arabic proper nouns (wilaya/street/campus names) into clean Latin
        if (hasArabic(out)) {
            out = transliterateArabicWords(out)
        }

        return out.replace(Regex("\\s+"), " ").trim()
    }

    private fun transliterateArabicWords(text: String): String {
        val sb = StringBuilder(text.length + 16)
        val tokens = text.split(Regex("\\s+"))
        for ((idx, tok) in tokens.withIndex()) {
            if (idx > 0) sb.append(' ')
            if (!hasArabic(tok)) {
                sb.append(tok)
            } else {
                sb.append(transliterateSingleArabicWord(tok))
            }
        }
        return sb.toString()
    }

    private fun transliterateSingleArabicWord(word: String): String {
        val sb = StringBuilder()
        var w = word
        if (w.startsWith("ال") && w.length > 3) {
            sb.append("El-")
            w = w.substring(2)
        }
        for ((i, ch) in w.withIndex()) {
            val mapped = when (ch) {
                'أ', 'إ', 'آ', 'ا' -> if (i == 0) "A" else "a"
                'ب' -> "b"
                'ت' -> "t"
                'ث' -> "th"
                'ج' -> "j"
                'ح' -> "h"
                'خ' -> "kh"
                'د' -> "d"
                'ذ' -> "dh"
                'ر' -> "r"
                'ز' -> "z"
                'س' -> "s"
                'ش' -> "ch"
                'ص' -> "s"
                'ض' -> "d"
                'ط' -> "t"
                'ظ' -> "z"
                'ع' -> "a"
                'غ' -> "gh"
                'ف' -> "f"
                'ق' -> "k"
                'ك' -> "k"
                'ل' -> "l"
                'م' -> "m"
                'ن' -> "n"
                'ه' -> "h"
                'ة' -> "a"
                'و', 'ؤ' -> "ou"
                'ي', 'ى', 'ئ' -> "i"
                'ء' -> ""
                in '\u064B'..'\u065F' -> "" // diacritics
                '٠' -> "0"; '١' -> "1"; '٢' -> "2"; '٣' -> "3"; '٤' -> "4"
                '٥' -> "5"; '٦' -> "6"; '٧' -> "7"; '٨' -> "8"; '٩' -> "9"
                else -> ch.toString()
            }
            sb.append(mapped)
        }
        val res = sb.toString()
        return if (res.isNotEmpty() && !res.startsWith("El-")) {
            res.replaceFirstChar { it.uppercaseChar() }
        } else {
            res
        }
    }
}
