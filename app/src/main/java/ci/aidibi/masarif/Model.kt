package ci.aidibi.masarif

import java.util.Calendar
import java.util.Locale

/** Pure Kotlin (no Android imports): the data model, categories, dates and number formats. */

object Lang { var ar = false }

fun L(en: String, ar: String): String = if (Lang.ar) ar else en

const val CUR = "FCFA"

const val EXP = 0
const val INC = 1
const val TRF = 2
// Debts with people. They move money in or out of an account, but are neither income nor spending.
const val BOR = 3   // I borrowed: the money came in, and I owe it
const val LEN = 4   // I lent: the money went out, and it is owed to me
const val PAY = 5   // I paid back what I owed
const val GOT = 6   // I was paid back what I lent

fun isDebt(type: Int): Boolean = type == BOR || type == LEN || type == PAY || type == GOT
/** Money that arrives on the account. */
fun isIn(type: Int): Boolean = type == INC || type == BOR || type == GOT
fun typeName(type: Int): String = when (type) {
    EXP -> L("Paid", "مدفوع"); INC -> L("Received", "وارد"); TRF -> L("Moved", "تحويل")
    BOR -> L("Borrowed", "اقتراض"); LEN -> L("Lent", "إقراض"); PAY -> L("Paid back", "سداد دين"); GOT -> L("Got back", "استرداد دين")
    else -> "?"
}

data class Account(val id: Long, val key: String, val name: String, val color: Int, val opening: Long,
                   val feeBp: Int = 0, val feeFree: Long = 0, val feeStep: Int = 1, val ids: String = "") {
    /** ids: what a receipt can name this account by: its phone number, its alias at the bank, the last 4 digits of a card. One space between. Never a whole card number. */
    val isCard: Boolean get() = key.startsWith("card_") || name.lowercase(Locale.ROOT).contains("visa")
    /**
     * What the operator takes when this amount leaves the account. feeBp: hundredths of a percent (100 = 1%).
     * feeFree: the part of the amount that costs nothing. feeStep: the fee goes up to the next multiple of it.
     * From the person's own receipts: the bank takes 0.8%; Wave takes 1% rounded up to 5, Orange 1% to the franc.
     */
    fun fee(amount: Long): Long {
        if (feeBp <= 0 || amount <= feeFree) return 0L
        val raw = (amount - feeFree) * feeBp / 10000.0
        return if (feeStep > 1) (Math.ceil(raw / feeStep - 1e-9) * feeStep).toLong() else Math.round(raw)
    }
    val label: String get() = if (name.isNotEmpty()) name else if (key == "cash") L("Cash", "نقدًا") else key
}

data class Group(val id: Long, val key: String, val name: String, val color: Int) {
    val label: String get() = if (name.isNotEmpty()) name else Defaults.groupLabel(key)
}

/** dir: 0 shows for payments and for income, 1 only when I pay, 2 only as a source of income. */
data class Party(val id: Long, val name: String, val group: Long, val dir: Int = 0, val phones: String = "", val noFee: Boolean = false) {
    /** phones: the numbers this party is known by, digits, one space between. A receipt that names only a number finds the party by it. */
    fun hasPhone(p: String): Boolean = p.isNotEmpty() && phones.split(' ').contains(p)
}

/** One movement of money. type EXP: paid from acc. INC: received on acc. TRF: moved from acc to toAcc. fee: what the operator took, on top. */
data class Tx(
    val id: Long = 0,
    val ts: Long,
    val created: Long,
    val type: Int,
    val amount: Long,
    val fee: Long = 0,
    val acc: Long,
    val toAcc: Long = 0,
    val party: Long = 0,
    val group: Long = 0,
    val note: String = "",
    val company: Boolean = false,
    val reimbursed: Boolean = false,
    val reimbTs: Long = 0,
    val reimbTx: Long = 0,
    // A movement received from a family member's phone: owner is the member, rid its id over there, and the names come as text.
    val owner: Long = 0,
    val rid: Long = 0,
    val xAcc: String = "",
    val xTo: String = "",
    val xParty: String = "",
    val xGroup: String = "",
    val xColor: Int = 0,
    /** The reference printed on the receipt this came from: sharing the same receipt twice makes one movement, not two. */
    val ref: String = "",
)

/** A photo (kind 0) or a voice note (kind 1) kept with a movement. file: its name in the app's own folder. */
data class Att(val id: Long, val tx: Long, val kind: Int, val file: String)

/** A family member who sends me their movements. party: who they are among my own parties, so what I gave them can be set beside what they spent. */
data class Member(val id: Long, val uid: String, val name: String, val party: Long, val updated: Long)

object Defaults {
    class G(val key: String, val en: String, val ar: String, val color: Int)
    val groups = listOf(
        G("family", "Family", "العائلة", 0xFFF2A93B.toInt()),
        G("bills", "Bills & subscriptions", "الفواتير والاشتراكات", 0xFF0FA3A3.toInt()),
        G("food", "Food", "الطعام", 0xFFEF6C3A.toInt()),
        G("transport", "Transport & fuel", "المواصلات والوقود", 0xFF2F80ED.toInt()),
        G("shopping", "Shopping", "المشتريات", 0xFFE0559A.toInt()),
        G("health", "Health", "الصحة", 0xFFE5484D.toInt()),
        G("work", "Work", "العمل", 0xFF3D6E8F.toInt()),
        G("fees", "Transfer fees", "رسوم التحويل", 0xFF8E5CF7.toInt()),
        G("other", "Other", "أخرى", 0xFF7D8B86.toInt()),
    )
    fun groupLabel(key: String): String = groups.firstOrNull { it.key == key }?.let { L(it.en, it.ar) } ?: key

    /** name, key, colour: close to each operator's own colour, names only. */
    val accounts = listOf(
        Triple("BNI", "", 0xFF12803F.toInt()),
        Triple("Wave", "", 0xFF16A9E0.toInt()),
        Triple("Orange Money", "", 0xFFF07800.toInt()),
        Triple("MTN MoMo", "", 0xFFD9A400.toInt()),
        Triple("", "cash", 0xFF6B7B74.toInt()),
    )
    val sources = listOf("PRESTICOM" to "work")
    val parties = listOf("CIE" to "bills", "Starlink" to "bills", "Netflix" to "bills", "Anthropic" to "bills", "Gemini" to "bills", "Fer" to "other", "Delivery" to "food")
    val palette = intArrayOf(0xFF12803F.toInt(), 0xFF16A9E0.toInt(), 0xFFF07800.toInt(), 0xFFD9A400.toInt(), 0xFF8E5CF7.toInt(), 0xFFE0559A.toInt(), 0xFFE5484D.toInt(), 0xFF0FA3A3.toInt(), 0xFF3D6E8F.toInt(), 0xFF6B7B74.toInt())
}

/** What one person and I owe each other. due: the day agreed for it, 0 when none was given. */
class Debt(val party: Long, val iOwe: Long, val owesMe: Long, val dueOwe: Long, val dueOwed: Long, val last: Long)

/** What counts as spending: an expense, or the fee of an expense, a transfer or a payment of a debt. */
class Spend(val tx: Tx, val amount: Long, val group: Long, val isFee: Boolean)

/** Everything that is saved, with the lookups and the sums that the screens share. */
class Book(val accounts: List<Account>, val groups: List<Group>, val parties: List<Party>, val txs: List<Tx>,
           val shared: List<Tx> = emptyList(), val members: List<Member> = emptyList(), val attCount: Map<Long, Int> = emptyMap()) {
    private val accMap = accounts.associateBy { it.id }
    private val groupMap = groups.associateBy { it.id }
    private val partyMap = parties.associateBy { it.id }
    val feeGroup: Long = groups.firstOrNull { it.key == "fees" }?.id ?: 0L
    val otherGroup: Long = groups.firstOrNull { it.key == "other" }?.id ?: 0L

    fun acc(id: Long): Account? = accMap[id]
    fun group(id: Long): Group? = groupMap[id]
    fun party(id: Long): Party? = partyMap[id]
    fun accName(id: Long): String = accMap[id]?.label ?: "?"
    fun groupName(id: Long): String = groupMap[id]?.label ?: L("Other", "أخرى")
    fun groupColor(id: Long): Int = groupMap[id]?.color ?: 0xFF7D8B86.toInt()

    fun accNameOf(t: Tx): String = if (t.owner != 0L) t.xAcc else accName(t.acc)
    fun groupNameOf(t: Tx): String = if (t.owner != 0L) t.xGroup.ifEmpty { L("Other", "أخرى") } else groupName(t.group)
    fun groupColorOf(t: Tx): Int = if (t.owner != 0L) (if (t.xColor != 0) t.xColor else 0xFF7D8B86.toInt()) else groupColor(t.group)

    fun title(t: Tx): String = when {
        t.owner != 0L && t.type == TRF -> t.xAcc + L(" → ", " ← ") + t.xTo
        t.owner != 0L && t.xParty.isNotEmpty() -> t.xParty
        t.owner != 0L && t.note.isNotEmpty() -> t.note
        t.owner != 0L -> if (t.type == INC) L("Income", "وارد") else groupNameOf(t)
        t.type == TRF -> accName(t.acc) + L(" → ", " ← ") + accName(t.toAcc)
        t.party != 0L && partyMap[t.party] != null -> partyMap[t.party]!!.name
        t.note.isNotEmpty() -> t.note
        t.type == INC -> L("Income", "وارد")
        isDebt(t.type) -> typeName(t.type)
        else -> groupName(t.group)
    }

    val spends: List<Spend> = txs.flatMap { t ->
        val out = ArrayList<Spend>(2)
        if (t.type == EXP) out.add(Spend(t, t.amount, t.group, false))
        if (t.fee > 0 && !isIn(t.type)) out.add(Spend(t, t.fee, feeGroup, true))
        out
    }
    val personal: List<Spend> = spends.filter { !it.tx.company }

    fun balance(accId: Long): Long {
        var b = accMap[accId]?.opening ?: 0L
        for (t in txs) {
            when (t.type) {
                EXP, LEN, PAY -> if (t.acc == accId) b -= t.amount + t.fee
                INC, BOR, GOT -> if (t.acc == accId) b += t.amount
                TRF -> { if (t.acc == accId) b -= t.amount + t.fee; if (t.toAcc == accId) b += t.amount }
            }
        }
        return b
    }

    /** The parties that make sense for this type: nobody is paid by Netflix, and a salary is not paid to an employer. */
    fun partiesFor(type: Int): List<Party> = if (isDebt(type)) partiesByUse else partiesByUse.filter { it.dir == 0 || (type == INC && it.dir == 2) || (type == EXP && it.dir == 1) }

    /** Who owes what, one line a person, the largest first. A debt paid back in full is not listed. */
    val debts: List<Debt> by lazy {
        txs.filter { isDebt(it.type) && it.party != 0L }.groupBy { it.party }.map { (p, ts) ->
            val owe = ts.filter { it.type == BOR }.sumOf { it.amount } - ts.filter { it.type == PAY }.sumOf { it.amount }
            val owed = ts.filter { it.type == LEN }.sumOf { it.amount } - ts.filter { it.type == GOT }.sumOf { it.amount }
            Debt(p, Math.max(0L, owe), Math.max(0L, owed),
                if (owe > 0) ts.filter { it.type == BOR && it.reimbTs > 0 }.maxOfOrNull { it.reimbTs } ?: 0L else 0L,
                if (owed > 0) ts.filter { it.type == LEN && it.reimbTs > 0 }.maxOfOrNull { it.reimbTs } ?: 0L else 0L,
                ts.maxOf { it.ts })
        }.filter { it.iOwe > 0 || it.owesMe > 0 }.sortedByDescending { it.iOwe + it.owesMe }
    }
    val iOwe: Long get() = debts.sumOf { it.iOwe }
    val owedToMe: Long get() = debts.sumOf { it.owesMe }

    /** How often each party was used: the most used come first where one is picked. */
    val partiesByUse: List<Party> by lazy {
        val n = txs.groupingBy { it.party }.eachCount()
        parties.sortedWith(compareByDescending<Party> { n[it.id] ?: 0 }.thenBy { it.name.lowercase(Locale.ROOT) })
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

    fun full(ts: Long): String = date(ts) + " " + cal(ts).get(Calendar.YEAR) + " · " + time(ts)
    /** "Today 14:05", "Yesterday", "12 Dec". */
    fun nice(ts: Long, now: Long): String {
        val d = dayStart(ts); val today = dayStart(now)
        return when {
            d == today -> L("Today", "اليوم") + " " + time(ts)
            d == addDays(today, -1) -> L("Yesterday", "أمس") + " " + time(ts)
            else -> date(ts) + " · " + time(ts)
        }
    }
}

/** The sums of now: personal spending and company money are kept apart. */
class Summary(book: Book, now: Long) {
    val ym = T.ym(now)
    private val today0 = T.dayStart(now)
    private val tomorrow0 = T.addDays(today0, 1)
    private val week0 = T.weekStart(now)
    private val month0 = T.monthStart(ym)
    private val next0 = T.monthStart(ym + 1)
    val month: Long = book.personal.filter { it.tx.ts in month0 until next0 }.sumOf { it.amount }
    val today: Long = book.personal.filter { it.tx.ts in today0 until tomorrow0 }.sumOf { it.amount }
    val week: Long = book.personal.filter { it.tx.ts in week0 until tomorrow0 }.sumOf { it.amount }
    val perDay: Long = month / T.dayOfMonth(now).coerceAtLeast(1)
    val income: Long = book.txs.filter { it.type == INC && it.ts in month0 until next0 }.sumOf { it.amount }
    val owedList: List<Tx> = book.txs.filter { it.type == EXP && it.company && !it.reimbursed }
    val owed: Long = owedList.sumOf { it.amount + it.fee }
    val companyMonth: Long = book.txs.filter { it.type == EXP && it.company && it.ts in month0 until next0 }.sumOf { it.amount + it.fee }
}

/** Finds, among the person's own accounts, parties and groups, what a receipt names in words. 0 when nothing fits. */
object Match {
    fun account(book: Book, service: String): Long {
        val s = service.lowercase(Locale.ROOT)
        if (s.isEmpty() || s == "other") return 0L
        if (s == "cash") return book.accounts.firstOrNull { it.key == "cash" }?.id ?: 0L
        // The prepaid Visa card of a wallet is an account of its own, with its own balance.
        if (s.endsWith("_card")) {
            val w = s.removeSuffix("_card")
            return (book.accounts.firstOrNull { it.key == "card_$w" } ?: book.accounts.firstOrNull { it.isCard && it.name.lowercase(Locale.ROOT).contains(w) })?.id ?: 0L
        }
        return (book.accounts.firstOrNull { !it.isCard && it.name.lowercase(Locale.ROOT).contains(s) } ?: book.accounts.firstOrNull { it.name.lowercase(Locale.ROOT).contains(s) })?.id ?: 0L
    }

    /** What is sent with a receipt so the reader can tell the person's accounts apart: the service word of each, and the numbers it goes by. */
    fun accountIds(book: Book): String = book.accounts.filter { it.ids.isNotEmpty() }.joinToString("; ") { a ->
        val n = a.name.lowercase(Locale.ROOT)
        val w = listOf("wave", "orange", "mtn", "bni").firstOrNull { n.contains(it) || a.key.endsWith(it) }
        (if (w == null) a.label else if (a.isCard) w + "_card" else w) + " = " + a.ids
    }

    fun party(book: Book, name: String, phone: String, type: Int): Long {
        val pool = book.partiesFor(type)
        pool.firstOrNull { it.hasPhone(phone) }?.let { return it.id }
        book.parties.firstOrNull { it.hasPhone(phone) }?.let { return it.id }
        val n = name.trim().lowercase(Locale.ROOT)
        if (n.isEmpty()) return 0L
        return pool.firstOrNull { it.name.lowercase(Locale.ROOT) == n }?.id ?: 0L
    }

    fun group(book: Book, hint: String, partyId: Long): Long {
        book.party(partyId)?.let { if (it.group != 0L) return it.group }
        val h = hint.trim().lowercase(Locale.ROOT)
        if (h.isEmpty()) return book.otherGroup
        return book.groups.firstOrNull { it.id != book.feeGroup && (it.key == h || it.label.lowercase(Locale.ROOT) == h || Defaults.groups.any { d -> d.key == it.key && d.en.lowercase(Locale.ROOT) == h }) }?.id ?: book.otherGroup
    }

    /** The group names sent with a receipt so the reader can suggest one. */
    fun groupNames(book: Book): String = book.groups.filter { it.id != book.feeGroup }.joinToString(", ") { g -> Defaults.groups.firstOrNull { it.key == g.key }?.en ?: g.label }
}
