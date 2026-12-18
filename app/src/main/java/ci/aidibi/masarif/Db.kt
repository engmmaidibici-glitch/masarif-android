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
    fun lastCompany(ctx: Context): Boolean = sp(ctx).getBoolean("last_company", false)
    fun setLastCompany(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("last_company", v).apply() }
}

class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "masarif.db", null, 1) {

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context): Db = inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE e (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, amount INTEGER NOT NULL, note TEXT NOT NULL, cat TEXT NOT NULL, company INTEGER NOT NULL DEFAULT 0, reimb INTEGER NOT NULL DEFAULT 0, reimb_ts INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX e_ts ON e (ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    private fun read(c: Cursor) = Expense(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4), c.getInt(5) != 0, c.getInt(6) != 0, c.getLong(7))

    /** Every expense, the newest first. */
    fun all(): List<Expense> {
        val out = ArrayList<Expense>()
        readableDatabase.rawQuery("SELECT id, ts, amount, note, cat, company, reimb, reimb_ts FROM e ORDER BY ts DESC, id DESC", null).use { c ->
            while (c.moveToNext()) out.add(read(c))
        }
        return out
    }

    fun one(id: Long): Expense? =
        readableDatabase.rawQuery("SELECT id, ts, amount, note, cat, company, reimb, reimb_ts FROM e WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) read(c) else null
        }

    private fun values(e: Expense) = ContentValues().apply {
        put("ts", e.ts); put("amount", e.amount); put("note", e.note); put("cat", e.cat)
        put("company", if (e.company) 1 else 0); put("reimb", if (e.company && e.reimbursed) 1 else 0); put("reimb_ts", if (e.company && e.reimbursed) e.reimbTs else 0L)
    }

    fun insert(e: Expense): Long = writableDatabase.insert("e", null, values(e))
    fun update(e: Expense) { writableDatabase.update("e", values(e), "id = ?", arrayOf(e.id.toString())) }
    fun delete(id: Long) { writableDatabase.delete("e", "id = ?", arrayOf(id.toString())) }

    fun setReimbursed(ids: Collection<Long>, on: Boolean, now: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) db.update("e", ContentValues().apply { put("reimb", if (on) 1 else 0); put("reimb_ts", if (on) now else 0L) }, "id = ? AND company = 1", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // Backup: one JSON file with every expense.
    fun toJson(): String {
        val arr = JSONArray()
        for (e in all()) arr.put(JSONObject().put("ts", e.ts).put("amount", e.amount).put("note", e.note).put("cat", e.cat).put("company", e.company).put("reimbursed", e.reimbursed).put("reimbTs", e.reimbTs))
        return JSONObject().put("app", "masarif").put("version", 1).put("expenses", arr).toString(1)
    }

    /** Returns how many expenses were added. replace: empties the table first. Otherwise, exact duplicates are skipped. */
    fun fromJson(text: String, replace: Boolean): Int {
        val arr = JSONObject(text).getJSONArray("expenses")
        val have: HashSet<String> = if (replace) HashSet() else all().map { it.ts.toString() + "|" + it.amount + "|" + it.note }.toHashSet()
        val db = writableDatabase
        var n = 0
        db.beginTransaction()
        try {
            if (replace) db.delete("e", null, null)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val e = Expense(0, o.getLong("ts"), o.getLong("amount"), o.optString("note", ""), Cats.get(o.optString("cat", "other")).key,
                    o.optBoolean("company", false), o.optBoolean("reimbursed", false), o.optLong("reimbTs", 0L))
                if (e.amount <= 0) continue
                if (have.add(e.ts.toString() + "|" + e.amount + "|" + e.note)) { db.insert("e", null, values(e)); n++ }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return n
    }
}
