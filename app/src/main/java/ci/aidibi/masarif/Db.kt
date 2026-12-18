package ci.aidibi.masarif

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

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
    fun lastAcc(ctx: Context): Long = sp(ctx).getLong("last_acc", 0L)
    fun setLastAcc(ctx: Context, v: Long) { sp(ctx).edit().putLong("last_acc", v).apply() }
}

/** Balances are open only for a while after the fingerprint: see MainActivity. */
object Session {
    var open = false
    var until = Long.MAX_VALUE
    fun visible(ctx: Context): Boolean = !Prefs.lock(ctx) || open
}

class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "masarif.db", null, 3) {

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context): Db = inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
        private const val TX_COLS = "id, ts, created, type, amount, fee, acc, to_acc, party, grp, note, company, reimb, reimb_ts, reimb_tx"
    }

    private fun schema(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE acc (id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '', color INTEGER NOT NULL, opening INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE grp (id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '', color INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE party (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, grp INTEGER NOT NULL DEFAULT 0, dir INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE tx (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, created INTEGER NOT NULL, type INTEGER NOT NULL, amount INTEGER NOT NULL, fee INTEGER NOT NULL DEFAULT 0, acc INTEGER NOT NULL, to_acc INTEGER NOT NULL DEFAULT 0, party INTEGER NOT NULL DEFAULT 0, grp INTEGER NOT NULL DEFAULT 0, note TEXT NOT NULL DEFAULT '', company INTEGER NOT NULL DEFAULT 0, reimb INTEGER NOT NULL DEFAULT 0, reimb_ts INTEGER NOT NULL DEFAULT 0, reimb_tx INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX tx_ts ON tx (ts)")
        for (g in Defaults.groups) db.insert("grp", null, ContentValues().apply { put("key", g.key); put("name", ""); put("color", g.color) })
        for ((name, key, color) in Defaults.accounts) db.insert("acc", null, ContentValues().apply { put("key", key); put("name", name); put("color", color) })
        for ((name, key) in Defaults.parties) db.insert("party", null, ContentValues().apply { put("name", name); put("grp", groupId(db, key)); put("dir", 1) })
        for ((name, key) in Defaults.sources) db.insert("party", null, ContentValues().apply { put("name", name); put("grp", groupId(db, key)); put("dir", 2) })
    }

    private fun groupId(db: SQLiteDatabase, key: String): Long = db.rawQuery("SELECT id FROM grp WHERE key = ?", arrayOf(key)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
    private fun cashId(db: SQLiteDatabase): Long = db.rawQuery("SELECT id FROM acc WHERE key = 'cash'", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 1L }

    override fun onCreate(db: SQLiteDatabase) { schema(db) }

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
        } else if (oldVersion < 3) {
            // Version 3: a party is someone I pay, a source of income, or both. The ones that came with the app are payees.
            db.execSQL("ALTER TABLE party ADD COLUMN dir INTEGER NOT NULL DEFAULT 0")
            for ((name, _) in Defaults.parties) db.execSQL("UPDATE party SET dir = 1 WHERE name = ? AND id NOT IN (SELECT party FROM tx WHERE type = 1)", arrayOf<Any>(name))
            for ((name, key) in Defaults.sources) db.insert("party", null, ContentValues().apply { put("name", name); put("grp", groupId(db, key)); put("dir", 2) })
        }
    }

    private fun readTx(c: Cursor) = Tx(c.getLong(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getLong(4), c.getLong(5), c.getLong(6), c.getLong(7), c.getLong(8), c.getLong(9),
        c.getString(10), c.getInt(11) != 0, c.getInt(12) != 0, c.getLong(13), c.getLong(14))

    /** Everything, the newest movement first. */
    fun book(): Book {
        val db = readableDatabase
        val accounts = ArrayList<Account>(); val groups = ArrayList<Group>(); val parties = ArrayList<Party>(); val txs = ArrayList<Tx>()
        db.rawQuery("SELECT id, key, name, color, opening FROM acc ORDER BY id", null).use { c -> while (c.moveToNext()) accounts.add(Account(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4))) }
        db.rawQuery("SELECT id, key, name, color FROM grp ORDER BY id", null).use { c -> while (c.moveToNext()) groups.add(Group(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3))) }
        db.rawQuery("SELECT id, name, grp, dir FROM party ORDER BY name COLLATE NOCASE", null).use { c -> while (c.moveToNext()) parties.add(Party(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3))) }
        db.rawQuery("SELECT $TX_COLS FROM tx ORDER BY ts DESC, id DESC", null).use { c -> while (c.moveToNext()) txs.add(readTx(c)) }
        return Book(accounts, groups, parties, txs)
    }

    fun tx(id: Long): Tx? = readableDatabase.rawQuery("SELECT $TX_COLS FROM tx WHERE id = ?", arrayOf(id.toString())).use { c -> if (c.moveToFirst()) readTx(c) else null }

    private fun values(t: Tx) = ContentValues().apply {
        put("ts", t.ts); put("created", t.created); put("type", t.type); put("amount", t.amount); put("fee", t.fee); put("acc", t.acc); put("to_acc", t.toAcc)
        put("party", t.party); put("grp", t.group); put("note", t.note); put("company", if (t.company) 1 else 0)
        put("reimb", if (t.reimbursed) 1 else 0); put("reimb_ts", t.reimbTs); put("reimb_tx", t.reimbTx)
    }

    fun insertTx(t: Tx): Long = writableDatabase.insert("tx", null, values(t))
    fun updateTx(t: Tx) { writableDatabase.update("tx", values(t), "id = ?", arrayOf(t.id.toString())) }

    /** Deleting a company expense also removes the income that its reimbursement made. */
    fun deleteTx(id: Long) {
        val t = tx(id) ?: return
        val db = writableDatabase
        if (t.reimbTx != 0L) db.delete("tx", "id = ?", arrayOf(t.reimbTx.toString()))
        db.delete("tx", "id = ?", arrayOf(id.toString()))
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
        root.put("accounts", JSONArray().apply { b.accounts.forEach { put(JSONObject().put("id", it.id).put("key", it.key).put("name", it.name).put("color", it.color).put("opening", it.opening)) } })
        root.put("groups", JSONArray().apply { b.groups.forEach { put(JSONObject().put("id", it.id).put("key", it.key).put("name", it.name).put("color", it.color)) } })
        root.put("parties", JSONArray().apply { b.parties.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("group", it.group).put("dir", it.dir)) } })
        root.put("tx", JSONArray().apply { b.txs.forEach { t ->
            put(JSONObject().put("id", t.id).put("ts", t.ts).put("created", t.created).put("type", t.type).put("amount", t.amount).put("fee", t.fee).put("acc", t.acc).put("toAcc", t.toAcc)
                .put("party", t.party).put("group", t.group).put("note", t.note).put("company", t.company).put("reimbursed", t.reimbursed).put("reimbTs", t.reimbTs).put("reimbTx", t.reimbTx))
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
            db.delete("tx", null, null); db.delete("party", null, null); db.delete("grp", null, null); db.delete("acc", null, null)
            for (i in 0 until accounts.length()) { val o = accounts.getJSONObject(i); db.insert("acc", null, ContentValues().apply { put("id", o.getLong("id")); put("key", o.optString("key")); put("name", o.optString("name")); put("color", o.getInt("color")); put("opening", o.optLong("opening")) }) }
            for (i in 0 until groups.length()) { val o = groups.getJSONObject(i); db.insert("grp", null, ContentValues().apply { put("id", o.getLong("id")); put("key", o.optString("key")); put("name", o.optString("name")); put("color", o.getInt("color")) }) }
            for (i in 0 until parties.length()) { val o = parties.getJSONObject(i); db.insert("party", null, ContentValues().apply { put("id", o.getLong("id")); put("name", o.getString("name")); put("grp", o.optLong("group")); put("dir", o.optInt("dir")) }) }
            for (i in 0 until txs.length()) {
                val o = txs.getJSONObject(i)
                db.insert("tx", null, values(Tx(0, o.getLong("ts"), o.optLong("created", o.getLong("ts")), o.getInt("type"), o.getLong("amount"), o.optLong("fee"), o.getLong("acc"), o.optLong("toAcc"),
                    o.optLong("party"), o.optLong("group"), o.optString("note"), o.optBoolean("company"), o.optBoolean("reimbursed"), o.optLong("reimbTs"), o.optLong("reimbTx"))).apply { put("id", o.getLong("id")) })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return txs.length()
    }
}
