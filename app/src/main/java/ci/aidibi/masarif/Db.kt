package ci.aidibi.masarif

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("masarif", Context.MODE_PRIVATE)

    /** Reads the language into Lang.ar. First run: Arabic when the phone is in Arabic, else English. */
    fun load(ctx: Context) {
        val saved = sp(ctx).getString("lang", null)
        Lang.ar = (saved ?: ctx.resources.configuration.locales[0].language) == "ar"
    }

    fun setLang(ctx: Context, ar: Boolean) { sp(ctx).edit().putString("lang", if (ar) "ar" else "en").apply(); Lang.ar = ar }
    fun budget(ctx: Context): Long = sp(ctx).getLong("budget", 0L)
    fun setBudget(ctx: Context, v: Long) { sp(ctx).edit().putLong("budget", v).apply() }
    fun theme(ctx: Context): Int = sp(ctx).getInt("theme", 0).coerceIn(0, 5)
    fun setTheme(ctx: Context, v: Int) { sp(ctx).edit().putInt("theme", v).apply() }
    /** When on, balances and income stay hidden until the fingerprint (or the phone's lock) opens them. */
    fun lock(ctx: Context): Boolean = sp(ctx).getBoolean("lock", true)
    fun setLock(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("lock", v).apply() }
    /** 0: dark follows the phone, 1: always light, 2: always dark. */
    fun dark(ctx: Context): Int = sp(ctx).getInt("dark", 0).coerceIn(0, 2)
    fun setDark(ctx: Context, v: Int) { sp(ctx).edit().putInt("dark", v).apply() }
    /** The person's name as receipts print it, so a transfer "sent to" that name is seen as one between their own accounts. */
    fun myName(ctx: Context): String = sp(ctx).getString("my_name", "") ?: ""
    fun setMyName(ctx: Context, v: String) { sp(ctx).edit().putString("my_name", v).apply() }
    fun lastAcc(ctx: Context): Long = sp(ctx).getLong("last_acc", 0L)
    fun setLastAcc(ctx: Context, v: Long) { sp(ctx).edit().putLong("last_acc", v).apply() }
    /** The person's own Claude API key, for reading receipts. It stays in the app's private storage on this phone. */
    fun apiKey(ctx: Context): String = sp(ctx).getString("api_key", "") ?: ""
    fun setApiKey(ctx: Context, v: String) { sp(ctx).edit().putString("api_key", v).apply() }
    /** The day the key stops working, as the person read it in the Console (0: not told). The app only warns by it. */
    fun keyExpiry(ctx: Context): Long = sp(ctx).getLong("key_expiry", 0L)
    fun setKeyExpiry(ctx: Context, v: Long) { sp(ctx).edit().putLong("key_expiry", v).apply() }
    fun myNumbers(ctx: Context): String = sp(ctx).getString("my_numbers", "") ?: ""
    fun setMyNumbers(ctx: Context, v: String) { sp(ctx).edit().putString("my_numbers", v).apply() }
    /** What tells this phone apart when its movements are sent to a parent. */
    fun uid(ctx: Context): String = sp(ctx).getString("uid", null) ?: UUID.randomUUID().toString().also { sp(ctx).edit().putString("uid", it).apply() }
    fun shareName(ctx: Context): String = sp(ctx).getString("share_name", "") ?: ""
    fun setShareName(ctx: Context, v: String) { sp(ctx).edit().putString("share_name", v).apply() }
    fun lastShare(ctx: Context): Long = sp(ctx).getLong("last_share", 0L)
    fun setLastShare(ctx: Context, v: Long) { sp(ctx).edit().putLong("last_share", v).apply() }
}

/** Balances are open only for a while after the fingerprint: see MainActivity. */
object Session {
    var open = false
    var until = Long.MAX_VALUE
    fun visible(ctx: Context): Boolean = !Prefs.lock(ctx) || open
}

class Db private constructor(private val ctx: Context) : SQLiteOpenHelper(ctx, "masarif.db", null, 8) {

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context): Db = inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
        private const val TX_COLS = "id, ts, created, type, amount, fee, acc, to_acc, party, grp, note, company, reimb, reimb_ts, reimb_tx, owner, rid, x_acc, x_to, x_party, x_group, x_color, ref"
        fun attDir(ctx: Context): File = File(ctx.filesDir, "att").apply { mkdirs() }
    }

    private fun schema(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE acc (id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '', color INTEGER NOT NULL, opening INTEGER NOT NULL DEFAULT 0, fee_bp INTEGER NOT NULL DEFAULT 0, fee_free INTEGER NOT NULL DEFAULT 0, fee_step INTEGER NOT NULL DEFAULT 1, ids TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE grp (id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '', color INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE party (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, grp INTEGER NOT NULL DEFAULT 0, dir INTEGER NOT NULL DEFAULT 0, phones TEXT NOT NULL DEFAULT '', nofee INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE tx (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, created INTEGER NOT NULL, type INTEGER NOT NULL, amount INTEGER NOT NULL, fee INTEGER NOT NULL DEFAULT 0, acc INTEGER NOT NULL, to_acc INTEGER NOT NULL DEFAULT 0, party INTEGER NOT NULL DEFAULT 0, grp INTEGER NOT NULL DEFAULT 0, note TEXT NOT NULL DEFAULT '', company INTEGER NOT NULL DEFAULT 0, reimb INTEGER NOT NULL DEFAULT 0, reimb_ts INTEGER NOT NULL DEFAULT 0, reimb_tx INTEGER NOT NULL DEFAULT 0, owner INTEGER NOT NULL DEFAULT 0, rid INTEGER NOT NULL DEFAULT 0, x_acc TEXT NOT NULL DEFAULT '', x_to TEXT NOT NULL DEFAULT '', x_party TEXT NOT NULL DEFAULT '', x_group TEXT NOT NULL DEFAULT '', x_color INTEGER NOT NULL DEFAULT 0, ref TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE INDEX tx_ts ON tx (ts)")
        extras(db)
        for (g in Defaults.groups) db.insert("grp", null, ContentValues().apply { put("key", g.key); put("name", ""); put("color", g.color) })
        for ((name, key, color) in Defaults.accounts) db.insert("acc", null, ContentValues().apply { put("key", key); put("name", name); put("color", color) })
        for ((name, key) in Defaults.parties) db.insert("party", null, ContentValues().apply { put("name", name); put("grp", groupId(db, key)); put("dir", 1) })
        for ((name, key) in Defaults.sources) db.insert("party", null, ContentValues().apply { put("name", name); put("grp", groupId(db, key)); put("dir", 2) })
        fees(db)
    }

    /** The fees the person's receipts show: the bank 0.8% of the amount; Wave 1% rounded up to 5; Orange 1% to the franc (MTN taken as Orange until a receipt says otherwise). Each can be changed in Settings. */
    private fun fees(db: SQLiteDatabase) {
        db.execSQL("UPDATE acc SET fee_bp = 80, fee_free = 0, fee_step = 1 WHERE name LIKE 'BNI%'")   // 50,000 costs 400
        db.execSQL("UPDATE acc SET fee_bp = 100, fee_free = 0, fee_step = 5 WHERE name LIKE 'Wave%'")       // 4,800 costs 50, not 48
        db.execSQL("UPDATE acc SET fee_bp = 100, fee_free = 0, fee_step = 1 WHERE name LIKE 'Orange%' OR name LIKE 'MTN%'")   // 4,800 costs 48
    }

    /** Version 7: the prepaid Visa card of Wave and of Orange Money, each an account with its own balance. No fee is set on them. */
    private fun cards(db: SQLiteDatabase) {
        for ((key, name, color) in listOf(Triple("card_wave", "Visa Wave", 0xFF0E86B8.toInt()), Triple("card_orange", "Visa Orange", 0xFFB85C00.toInt()))) {
            val there = db.rawQuery("SELECT id FROM acc WHERE key = ? OR name = ?", arrayOf(key, name)).use { it.moveToFirst() }
            if (!there) db.insert("acc", null, ContentValues().apply { put("key", key); put("name", name); put("color", color) })
        }
    }

    /** Version 4: attachments, and family members who send their movements. */
    private fun extras(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE att (id INTEGER PRIMARY KEY AUTOINCREMENT, tx INTEGER NOT NULL, kind INTEGER NOT NULL, file TEXT NOT NULL)")
        db.execSQL("CREATE INDEX att_tx ON att (tx)")
        db.execSQL("CREATE TABLE member (id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL, name TEXT NOT NULL, party INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL DEFAULT 0)")
    }

    private fun groupId(db: SQLiteDatabase, key: String): Long = db.rawQuery("SELECT id FROM grp WHERE key = ?", arrayOf(key)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
    private fun cashId(db: SQLiteDatabase): Long = db.rawQuery("SELECT id FROM acc WHERE key = 'cash'", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 1L }

    override fun onCreate(db: SQLiteDatabase) { schema(db); cards(db) }

    /** Version 1 had one table of expenses: they are kept, paid in cash, each in the group nearest to its old category. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            schema(db)
            val cash = cashId(db)
            val map = mapOf("food" to "food", "transport" to "transport", "fuel" to "transport", "home" to "bills", "phone" to "bills", "shopping" to "shopping",
                "health" to "health", "family" to "family", "leisure" to "other", "work" to "work", "other" to "other")
            db.rawQuery("SELECT ts, amount, note, cat, company, reimb, reimb_ts FROM e", null).use { c ->
                while (c.moveToNext()) db.insert("tx", null, ContentValues().apply {
                    put("ts", c.getLong(0)); put("created", c.getLong(0)); put("type", EXP); put("amount", c.getLong(1)); put("acc", cash)
                    put("note", c.getString(2)); put("grp", groupId(db, map[c.getString(3)] ?: "other"))
                    put("company", c.getInt(4)); put("reimb", c.getInt(5)); put("reimb_ts", c.getLong(6))
                })
            }
            db.execSQL("DROP TABLE e")
            cards(db)
            return
        }
        if (oldVersion < 4) {
            for (c in listOf("owner INTEGER NOT NULL DEFAULT 0", "rid INTEGER NOT NULL DEFAULT 0", "x_acc TEXT NOT NULL DEFAULT ''", "x_to TEXT NOT NULL DEFAULT ''", "x_party TEXT NOT NULL DEFAULT ''", "x_group TEXT NOT NULL DEFAULT ''", "x_color INTEGER NOT NULL DEFAULT 0"))
                db.execSQL("ALTER TABLE tx ADD COLUMN $c")
            extras(db)
        }
        if (oldVersion < 5) {
            // Version 5: fees of each account, phone numbers of parties, the receipt reference of a movement.
            db.execSQL("ALTER TABLE acc ADD COLUMN fee_bp INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE acc ADD COLUMN fee_free INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE acc ADD COLUMN fee_step INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE party ADD COLUMN phones TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE party ADD COLUMN nofee INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE tx ADD COLUMN ref TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 6) fees(db)
        // Version 8: the bank takes its 0.8% on the whole amount. Only the rule this app set itself is changed, not one the person typed.
        if (oldVersion in 5..7) db.execSQL("UPDATE acc SET fee_free = 0 WHERE name LIKE 'BNI%' AND fee_bp = 80 AND fee_free = 8000")
        if (oldVersion < 7) { db.execSQL("ALTER TABLE acc ADD COLUMN ids TEXT NOT NULL DEFAULT ''"); cards(db) }
        if (oldVersion < 3) {
            // Version 3: a party is someone I pay, a source of income, or both. The ones that came with the app are payees.
            db.execSQL("ALTER TABLE party ADD COLUMN dir INTEGER NOT NULL DEFAULT 0")
            for ((name, _) in Defaults.parties) db.execSQL("UPDATE party SET dir = 1 WHERE name = ? AND id NOT IN (SELECT party FROM tx WHERE type = 1)", arrayOf<Any>(name))
            for ((name, key) in Defaults.sources) db.insert("party", null, ContentValues().apply { put("name", name); put("grp", groupId(db, key)); put("dir", 2) })
        }
    }

    private fun readTx(c: Cursor) = Tx(c.getLong(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getLong(4), c.getLong(5), c.getLong(6), c.getLong(7), c.getLong(8), c.getLong(9),
        c.getString(10), c.getInt(11) != 0, c.getInt(12) != 0, c.getLong(13), c.getLong(14),
        c.getLong(15), c.getLong(16), c.getString(17), c.getString(18), c.getString(19), c.getString(20), c.getInt(21), c.getString(22))

    /** Everything, the newest movement first. */
    fun book(): Book {
        val db = readableDatabase
        val accounts = ArrayList<Account>(); val groups = ArrayList<Group>(); val parties = ArrayList<Party>(); val txs = ArrayList<Tx>()
        db.rawQuery("SELECT id, key, name, color, opening, fee_bp, fee_free, fee_step, ids FROM acc ORDER BY id", null).use { c -> while (c.moveToNext()) accounts.add(Account(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4), c.getInt(5), c.getLong(6), c.getInt(7), c.getString(8))) }
        db.rawQuery("SELECT id, key, name, color FROM grp ORDER BY id", null).use { c -> while (c.moveToNext()) groups.add(Group(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3))) }
        db.rawQuery("SELECT id, name, grp, dir, phones, nofee FROM party ORDER BY name COLLATE NOCASE", null).use { c -> while (c.moveToNext()) parties.add(Party(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3), c.getString(4), c.getInt(5) != 0)) }
        val shared = ArrayList<Tx>(); val members = ArrayList<Member>(); val attCount = HashMap<Long, Int>()
        db.rawQuery("SELECT $TX_COLS FROM tx ORDER BY ts DESC, id DESC", null).use { c -> while (c.moveToNext()) { val t = readTx(c); if (t.owner == 0L) txs.add(t) else shared.add(t) } }
        db.rawQuery("SELECT id, uid, name, party, updated FROM member ORDER BY id", null).use { c -> while (c.moveToNext()) members.add(Member(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4))) }
        db.rawQuery("SELECT tx, COUNT(*) FROM att GROUP BY tx", null).use { c -> while (c.moveToNext()) attCount[c.getLong(0)] = c.getInt(1) }
        return Book(accounts, groups, parties, txs, shared, members, attCount)
    }

    fun tx(id: Long): Tx? = readableDatabase.rawQuery("SELECT $TX_COLS FROM tx WHERE id = ?", arrayOf(id.toString())).use { c -> if (c.moveToFirst()) readTx(c) else null }

    private fun values(t: Tx) = ContentValues().apply {
        put("ts", t.ts); put("created", t.created); put("type", t.type); put("amount", t.amount); put("fee", t.fee); put("acc", t.acc); put("to_acc", t.toAcc)
        put("party", t.party); put("grp", t.group); put("note", t.note); put("company", if (t.company) 1 else 0)
        put("reimb", if (t.reimbursed) 1 else 0); put("reimb_ts", t.reimbTs); put("reimb_tx", t.reimbTx)
        put("owner", t.owner); put("rid", t.rid); put("x_acc", t.xAcc); put("x_to", t.xTo); put("x_party", t.xParty); put("x_group", t.xGroup); put("x_color", t.xColor); put("ref", t.ref)
    }

    fun insertTx(t: Tx): Long = writableDatabase.insert("tx", null, values(t))
    fun updateTx(t: Tx) { writableDatabase.update("tx", values(t), "id = ?", arrayOf(t.id.toString())) }

    /** Deleting a company expense also removes the income that its reimbursement made. */
    fun deleteTx(id: Long) {
        val t = tx(id) ?: return
        val db = writableDatabase
        if (t.reimbTx != 0L) db.delete("tx", "id = ?", arrayOf(t.reimbTx.toString()))
        for (a in atts(id)) deleteAtt(a)
        db.delete("tx", "id = ?", arrayOf(id.toString()))
    }

    // attachments
    fun atts(txId: Long): List<Att> {
        val out = ArrayList<Att>()
        readableDatabase.rawQuery("SELECT id, tx, kind, file FROM att WHERE tx = ? ORDER BY id", arrayOf(txId.toString())).use { c -> while (c.moveToNext()) out.add(Att(c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3))) }
        return out
    }
    fun allAtts(): List<Att> {
        val out = ArrayList<Att>()
        readableDatabase.rawQuery("SELECT id, tx, kind, file FROM att ORDER BY tx, id", null).use { c -> while (c.moveToNext()) out.add(Att(c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3))) }
        return out
    }
    fun addAtt(txId: Long, kind: Int, file: String): Long = writableDatabase.insert("att", null, ContentValues().apply { put("tx", txId); put("kind", kind); put("file", file) })
    fun deleteAtt(a: Att) { writableDatabase.delete("att", "id = ?", arrayOf(a.id.toString())); File(attDir(ctx), a.file).delete() }

    // family members
    fun saveMember(id: Long, uid: String, name: String, party: Long, updated: Long): Long {
        val v = ContentValues().apply { put("uid", uid); put("name", name); put("party", party); put("updated", updated) }
        return if (id == 0L) writableDatabase.insert("member", null, v) else { writableDatabase.update("member", v, "id = ?", arrayOf(id.toString())); id }
    }
    /** Forgets a member and everything that came from their phone. My own movements stay. */
    fun deleteMember(m: Member) {
        val ids = ArrayList<Long>()
        readableDatabase.rawQuery("SELECT id FROM tx WHERE owner = ?", arrayOf(m.id.toString())).use { c -> while (c.moveToNext()) ids.add(c.getLong(0)) }
        for (id in ids) { for (a in atts(id)) deleteAtt(a); writableDatabase.delete("tx", "id = ?", arrayOf(id.toString())) }
        writableDatabase.delete("member", "id = ?", arrayOf(m.id.toString()))
    }

    /** The company paid these back onto one account: each becomes reimbursed, and one income is written for the sum. */
    fun reimburse(list: List<Tx>, accId: Long, now: Long, note: String) {
        if (list.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (t in list) {
                val income = db.insert("tx", null, values(Tx(0, now, now, INC, t.amount + t.fee, 0, accId, note = note, company = true)))
                db.update("tx", ContentValues().apply { put("reimb", 1); put("reimb_ts", now); put("reimb_tx", income) }, "id = ?", arrayOf(t.id.toString()))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun unReimburse(t: Tx) {
        val db = writableDatabase
        if (t.reimbTx != 0L) db.delete("tx", "id = ?", arrayOf(t.reimbTx.toString()))
        db.update("tx", ContentValues().apply { put("reimb", 0); put("reimb_ts", 0L); put("reimb_tx", 0L) }, "id = ?", arrayOf(t.id.toString()))
    }

    fun saveAccount(id: Long, name: String, color: Int, opening: Long): Long {
        val v = ContentValues().apply { put("name", name); put("color", color); put("opening", opening) }
        return if (id == 0L) writableDatabase.insert("acc", null, v) else { writableDatabase.update("acc", v, "id = ?", arrayOf(id.toString())); id }
    }

    fun setAccountFee(id: Long, bp: Int, free: Long, step: Int) {
        writableDatabase.update("acc", ContentValues().apply { put("fee_bp", bp); put("fee_free", free); put("fee_step", step) }, "id = ?", arrayOf(id.toString()))
    }
    fun setAccountIds(id: Long, ids: String) { writableDatabase.update("acc", ContentValues().apply { put("ids", ids.trim()) }, "id = ?", arrayOf(id.toString())) }
    fun setOpening(id: Long, opening: Long) { writableDatabase.update("acc", ContentValues().apply { put("opening", opening) }, "id = ?", arrayOf(id.toString())) }
    fun setPartyNoFee(id: Long, on: Boolean) { writableDatabase.update("party", ContentValues().apply { put("nofee", if (on) 1 else 0) }, "id = ?", arrayOf(id.toString())) }
    fun setPartyPhones(id: Long, phones: String) { writableDatabase.update("party", ContentValues().apply { put("phones", phones.trim()) }, "id = ?", arrayOf(id.toString())) }
    /** A movement with this receipt reference, if one was saved before. */
    fun byRef(ref: String): Tx? = if (ref.isEmpty()) null else readableDatabase.rawQuery("SELECT $TX_COLS FROM tx WHERE ref = ? AND owner = 0 LIMIT 1", arrayOf(ref)).use { c -> if (c.moveToFirst()) readTx(c) else null }

    /** Only an account with no movement can go. */
    fun deleteAccount(id: Long): Boolean {
        val used = readableDatabase.rawQuery("SELECT COUNT(*) FROM tx WHERE acc = ? OR to_acc = ?", arrayOf(id.toString(), id.toString())).use { c -> c.moveToFirst(); c.getInt(0) }
        if (used > 0) return false
        writableDatabase.delete("acc", "id = ?", arrayOf(id.toString()))
        return true
    }

    fun saveGroup(id: Long, name: String, color: Int): Long {
        val v = ContentValues().apply { put("name", name); put("color", color) }
        return if (id == 0L) writableDatabase.insert("grp", null, v) else { writableDatabase.update("grp", v, "id = ?", arrayOf(id.toString())); id }
    }

    fun saveParty(id: Long, name: String, group: Long, dir: Int): Long {
        val v = ContentValues().apply { put("name", name); put("grp", group); put("dir", dir) }
        val db = writableDatabase
        if (id == 0L) return db.insert("party", null, v)
        db.update("party", v, "id = ?", arrayOf(id.toString()))
        return id
    }

    /** The movements of a deleted party keep its name as their note. */
    fun deleteParty(p: Party) {
        val db = writableDatabase
        db.execSQL("UPDATE tx SET note = CASE WHEN note = '' THEN ? ELSE ? || ' · ' || note END, party = 0 WHERE party = ?", arrayOf<Any>(p.name, p.name, p.id))
        db.delete("party", "id = ?", arrayOf(p.id.toString()))
    }

    // Backup: one JSON file with everything.
    fun toJson(): String {
        val b = book()
        val root = JSONObject().put("app", "masarif").put("version", 2)
        root.put("accounts", JSONArray().apply { b.accounts.forEach { put(JSONObject().put("id", it.id).put("key", it.key).put("name", it.name).put("color", it.color).put("opening", it.opening).put("feeBp", it.feeBp).put("feeFree", it.feeFree).put("feeStep", it.feeStep).put("ids", it.ids)) } })
        root.put("groups", JSONArray().apply { b.groups.forEach { put(JSONObject().put("id", it.id).put("key", it.key).put("name", it.name).put("color", it.color)) } })
        root.put("parties", JSONArray().apply { b.parties.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("group", it.group).put("dir", it.dir).put("phones", it.phones).put("noFee", it.noFee)) } })
        root.put("tx", JSONArray().apply { b.txs.forEach { t ->
            put(JSONObject().put("id", t.id).put("ts", t.ts).put("created", t.created).put("type", t.type).put("amount", t.amount).put("fee", t.fee).put("acc", t.acc).put("toAcc", t.toAcc)
                .put("party", t.party).put("group", t.group).put("note", t.note).put("company", t.company).put("reimbursed", t.reimbursed).put("reimbTs", t.reimbTs).put("reimbTx", t.reimbTx).put("ref", t.ref))
        } })
        return root.toString(1)
    }

    /** Replaces everything on the phone by the content of a backup. Returns the number of movements. Throws on a file that is no backup. */
    fun fromJson(text: String): Int {
        val root = JSONObject(text)
        if (root.optString("app") != "masarif" || root.optInt("version") < 2) throw IllegalArgumentException("not a backup")
        val accounts = root.getJSONArray("accounts"); val groups = root.getJSONArray("groups"); val parties = root.getJSONArray("parties"); val txs = root.getJSONArray("tx")
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("tx", "owner = 0", null); db.delete("party", null, null); db.delete("grp", null, null); db.delete("acc", null, null)
            for (i in 0 until accounts.length()) { val o = accounts.getJSONObject(i); db.insert("acc", null, ContentValues().apply { put("id", o.getLong("id")); put("key", o.optString("key")); put("name", o.optString("name")); put("color", o.getInt("color")); put("opening", o.optLong("opening")); put("fee_bp", o.optInt("feeBp")); put("fee_free", o.optLong("feeFree")); put("fee_step", o.optInt("feeStep", 1)); put("ids", o.optString("ids")) }) }
            for (i in 0 until groups.length()) { val o = groups.getJSONObject(i); db.insert("grp", null, ContentValues().apply { put("id", o.getLong("id")); put("key", o.optString("key")); put("name", o.optString("name")); put("color", o.getInt("color")) }) }
            for (i in 0 until parties.length()) { val o = parties.getJSONObject(i); db.insert("party", null, ContentValues().apply { put("id", o.getLong("id")); put("name", o.getString("name")); put("grp", o.optLong("group")); put("dir", o.optInt("dir")); put("phones", o.optString("phones")); put("nofee", if (o.optBoolean("noFee")) 1 else 0) }) }
            for (i in 0 until txs.length()) {
                val o = txs.getJSONObject(i)
                db.insert("tx", null, values(Tx(0, o.getLong("ts"), o.optLong("created", o.getLong("ts")), o.getInt("type"), o.getLong("amount"), o.optLong("fee"), o.getLong("acc"), o.optLong("toAcc"),
                    o.optLong("party"), o.optLong("group"), o.optString("note"), o.optBoolean("company"), o.optBoolean("reimbursed"), o.optLong("reimbTs"), o.optLong("reimbTx"), ref = o.optString("ref"))).apply { put("id", o.getLong("id")) })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return txs.length()
    }
}
