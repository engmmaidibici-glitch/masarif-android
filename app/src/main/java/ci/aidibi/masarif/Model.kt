package ci.aidibi.masarif

import java.util.Calendar
import java.util.Locale

/** Pure Kotlin (no Android imports): the data model, categories, dates and number formats. */

object Lang { var ar = false }

fun L(en: String, ar: String): String = if (Lang.ar) ar else en

const val CUR = "FCFA"

data class Expense(
    val id: Long = 0,
    val ts: Long,
    val amount: Long,
    val note: String,
    val cat: String,
    val company: Boolean = false,
    val reimbursed: Boolean = false,
    val reimbTs: Long = 0,
)

class Cat(val key: String, val emoji: String, val en: String, val ar: String, val color: Int, val words: List<String>) {
    val label: String get() = L(en, ar)
}

object Cats {
    val all: List<Cat> = listOf(
        Cat("food", "🍽️", "Food", "أكل", 0xFFEF6C3A.toInt(), listOf(
            "food", "resto", "restaurant", "lunch", "dinner", "breakfast", "cafe", "café", "coffee", "pizza", "burger", "sandwich",
            "supermarche", "supermarché", "supermarket", "market", "marché", "marche", "grocery", "groceries", "pain", "eau", "water",
            "manger", "repas", "dejeuner", "déjeuner", "diner", "dîner", "poulet", "viande", "poisson", "fruits", "legumes", "légumes",
            "أكل", "اكل", "مطعم", "غدا", "غداء", "عشا", "عشاء", "فطور", "ترويقة", "قهوة", "سوبرماركت", "خبز", "مي", "خضرة", "خضار",
            "لحمة", "دجاج", "منقوشة", "شاورما", "سمك", "فواكه", "حلو", "عصير")),
        Cat("transport", "🚕", "Transport", "مواصلات", 0xFF2F80ED.toInt(), listOf(
            "taxi", "yango", "uber", "bus", "gbaka", "woro", "transport", "trajet", "peage", "péage", "parking", "billet", "ticket",
            "vol", "flight", "avion", "train", "تكسي", "تاكسي", "باص", "مواصلات", "نقل", "موقف", "تذكرة", "طيارة", "سفر")),
        Cat("fuel", "⛽", "Fuel & car", "بنزين وسيارة", 0xFF8E5CF7.toInt(), listOf(
            "essence", "carburant", "gasoil", "gazoil", "diesel", "fuel", "gas", "petrol", "vidange", "garage", "mecanicien", "mécanicien",
            "pneu", "lavage", "voiture", "car", "بنزين", "مازوت", "ديزل", "سيارة", "غيار", "زيت", "كراج", "ميكانيكي", "دولاب", "غسيل")),
        Cat("home", "🏠", "Home & bills", "بيت وفواتير", 0xFF0FA3A3.toInt(), listOf(
            "loyer", "rent", "cie", "sodeci", "electricite", "électricité", "electricity", "courant", "facture", "bill", "gaz", "maison",
            "menage", "ménage", "gardien", "plombier", "meuble", "آجار", "اجار", "إيجار", "ايجار", "كهربا", "كهرباء", "فاتورة", "غاز",
            "بيت", "ناطور", "تنظيف", "سنكري", "فرش")),
        Cat("phone", "📱", "Phone & internet", "تلفون وإنترنت", 0xFF4F6BED.toInt(), listOf(
            "orange", "mtn", "moov", "credit", "crédit", "unite", "unité", "unites", "unités", "forfait", "internet", "wifi", "data",
            "recharge", "phone", "telephone", "téléphone", "abonnement", "netflix", "رصيد", "تلفون", "انترنت", "إنترنت", "تشريج",
            "وحدات", "اشتراك", "واي")),
        Cat("shopping", "🛍️", "Shopping", "مشتريات", 0xFFE0559A.toInt(), listOf(
            "shopping", "habits", "vetement", "vêtement", "vetements", "vêtements", "chaussure", "chaussures", "clothes", "shoes", "cadeau",
            "gift", "amazon", "ثياب", "تياب", "صباط", "حذاء", "هدية", "مشتريات", "غراض", "أغراض")),
        Cat("health", "💊", "Health", "صحة", 0xFFE5484D.toInt(), listOf(
            "pharmacie", "pharmacy", "medicament", "médicament", "medicaments", "médicaments", "docteur", "doctor", "medecin", "médecin",
            "clinique", "hopital", "hôpital", "hospital", "analyse", "dentiste", "صيدلية", "دوا", "دواء", "دكتور", "حكيم", "مستشفى",
            "تحليل", "أسنان", "اسنان")),
        Cat("family", "👨‍👩‍👧", "Family & kids", "عيلة وولاد", 0xFFF2A93B.toInt(), listOf(
            "ecole", "école", "school", "scolarite", "scolarité", "enfant", "enfants", "kids", "jouet", "jouets", "couche", "couches",
            "lait", "famille", "مدرسة", "ولاد", "أولاد", "اولاد", "لعبة", "العاب", "ألعاب", "حفاضات", "حليب", "عيلة", "قسط")),
        Cat("leisure", "🎮", "Leisure", "ترفيه", 0xFF2FB573.toInt(), listOf(
            "cinema", "cinéma", "sortie", "jeu", "jeux", "game", "games", "playstation", "sport", "gym", "piscine", "hotel", "hôtel",
            "voyage", "vacances", "coiffeur", "barber", "سينما", "طلعة", "سهرة", "لعب", "نادي", "رياضة", "مسبح", "فندق", "رحلة",
            "حلاق", "أركيلة", "اركيلة")),
        Cat("work", "🧰", "Work", "شغل", 0xFF3D6E8F.toInt(), listOf(
            "chantier", "materiel", "matériel", "materiaux", "matériaux", "ciment", "fer", "gravier", "sable", "ouvrier", "ouvriers",
            "main", "impression", "tirage", "plan", "plans", "bureau", "fourniture", "fournitures", "drone", "batterie", "mission",
            "perdiem", "location", "engin", "شغل", "ورشة", "عمال", "عامل", "ترابة", "حديد", "رمل", "بحص", "طباعة", "مكتب", "مهمة",
            "معدات", "قرطاسية")),
        Cat("other", "📌", "Other", "غير شي", 0xFF7D8B86.toInt(), emptyList()),
    )

    fun get(key: String): Cat = all.firstOrNull { it.key == key } ?: all.last()

    /** Guess a category from the words of the note; "other" when nothing matches. */
    fun guess(note: String): String {
        val toks = note.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.flatMap { t ->
            val stripped = when {
                t.length > 4 && t.startsWith("بال") -> t.substring(3)
                t.length > 3 && (t.startsWith("ال") || t.startsWith("لل")) -> t.substring(2)
                else -> t
            }
            if (stripped == t) listOf(t) else listOf(t, stripped)
        }
        for (c in all) {
            if (toks.any { t -> c.words.any { w -> t == w || (w.length >= 5 && t.startsWith(w)) } }) return c.key
        }
        return "other"
    }
}

fun money(v: Long): String = String.format(Locale.US, "%,d", v)

/** 1,250,000 -> 1.25M, 45,300 -> 45.3K: for tight places (widget, chart). */
fun moneyShort(v: Long): String = when {
    v >= 1_000_000 -> trimZero(String.format(Locale.US, "%.2f", v / 1_000_000.0)) + "M"
    v >= 10_000 -> trimZero(String.format(Locale.US, "%.1f", v / 1000.0)) + "K"
    else -> money(v)
}

private fun trimZero(s: String): String = if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s

/** Amount typed by hand: "5000", "5 000", "5,000", "5.000", "2.5k", Arabic digits too. Null when not a positive amount. */
fun parseAmount(text: String): Long? {
    var s = text.trim().map { ch ->
        when (ch) {
            in '\u0660'..'\u0669' -> '0' + (ch - '\u0660')
            in '\u06F0'..'\u06F9' -> '0' + (ch - '\u06F0')
            else -> ch
        }
    }.joinToString("").lowercase(Locale.ROOT).replace(" ", "").replace("\u00A0", "")
    var mult = 1.0
    if (s.endsWith("k") || s.endsWith("ك")) { mult = 1000.0; s = s.dropLast(1) }
    if (s.endsWith("m")) { mult = 1_000_000.0; s = s.dropLast(1) }
    if (s.isEmpty()) return null
    val grouped = Regex("^\\d{1,3}([.,]\\d{3})+$")
    val v: Double = if (grouped.matches(s)) s.replace(".", "").replace(",", "").toDouble()
    else s.replace(',', '.').toDoubleOrNull() ?: return null
    val r = Math.round(v * mult)
    return if (r > 0 && r < 100_000_000_000L) r else null
}

object T {
    private val EN = arrayOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
    private val AR = arrayOf("كانون الثاني", "شباط", "آذار", "نيسان", "أيار", "حزيران", "تموز", "آب", "أيلول", "تشرين الأول", "تشرين الثاني", "كانون الأول")

    private fun cal(ts: Long): Calendar = Calendar.getInstance().apply { timeInMillis = ts }

    fun dayStart(ts: Long): Long = cal(ts).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun addDays(dayStartTs: Long, n: Int): Long = cal(dayStartTs).apply { add(Calendar.DAY_OF_MONTH, n) }.let { dayStart(it.timeInMillis + 3_600_000L * 2) }

    /** Monday of the week that holds ts. */
    fun weekStart(ts: Long): Long {
        val c = cal(dayStart(ts))
        val back = (c.get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7
        return addDays(c.timeInMillis, -back)
    }

    /** A month as one number: year * 12 + month (0..11). */
    fun ym(ts: Long): Int = cal(ts).let { it.get(Calendar.YEAR) * 12 + it.get(Calendar.MONTH) }

    fun monthStart(ym: Int): Long = Calendar.getInstance().apply {
        clear(); set(ym / 12, ym % 12, 1, 0, 0, 0)
    }.timeInMillis

    fun daysInMonth(ym: Int): Int = cal(monthStart(ym)).getActualMaximum(Calendar.DAY_OF_MONTH)
    fun dayOfMonth(ts: Long): Int = cal(ts).get(Calendar.DAY_OF_MONTH)

    fun monthName(ym: Int): String = (if (Lang.ar) AR else EN)[ym % 12]
    fun monthShort(ym: Int): String = if (Lang.ar) AR[ym % 12] else EN[ym % 12].take(3)
    fun monthYear(ym: Int): String = monthName(ym) + " " + (ym / 12)

    fun time(ts: Long): String = cal(ts).let { String.format(Locale.US, "%02d:%02d", it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) }
    fun date(ts: Long): String = cal(ts).let { it.get(Calendar.DAY_OF_MONTH).toString() + " " + monthShort(it.get(Calendar.YEAR) * 12 + it.get(Calendar.MONTH)) }
    fun iso(ts: Long): String = cal(ts).let { String.format(Locale.US, "%04d-%02d-%02d", it.get(Calendar.YEAR), it.get(Calendar.MONTH) + 1, it.get(Calendar.DAY_OF_MONTH)) }

    /** "Today 14:05", "Yesterday", "12 Dec". */
    fun nice(ts: Long, now: Long): String {
        val d = dayStart(ts); val today = dayStart(now)
        return when {
            d == today -> L("Today", "اليوم") + " " + time(ts)
            d == addDays(today, -1) -> L("Yesterday", "مبارح")
            else -> date(ts)
        }
    }
}

/** The sums that the screens and the widget show. Personal spending and company money are kept apart. */
class Summary(all: List<Expense>, now: Long) {
    val ym = T.ym(now)
    private val today0 = T.dayStart(now)
    private val week0 = T.weekStart(now)
    private val month0 = T.monthStart(ym)
    private val next0 = T.monthStart(ym + 1)
    private val personal = all.filter { !it.company }
    val month: Long = personal.filter { it.ts in month0 until next0 }.sumOf { it.amount }
    val today: Long = personal.filter { it.ts >= today0 && it.ts < T.addDays(today0, 1) }.sumOf { it.amount }
    val week: Long = personal.filter { it.ts >= week0 && it.ts < T.addDays(today0, 1) }.sumOf { it.amount }
    val perDay: Long = month / T.dayOfMonth(now).coerceAtLeast(1)
    val owedList: List<Expense> = all.filter { it.company && !it.reimbursed }
    val owed: Long = owedList.sumOf { it.amount }
    val companyMonth: Long = all.filter { it.company && it.ts in month0 until next0 }.sumOf { it.amount }
}
