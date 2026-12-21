package ci.aidibi.masarif

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Toast
import java.io.File

/**
 * Receives what another app shares with Masarif: the receipt picture of Wave, the PDF of Orange or of the bank, the text of an SMS,
 * a screenshot of a list of operations. It keeps the file as an attachment, reads it, and opens the sheet filled in, to check and save.
 */
class ShareActivity : Activity() {
    private lateinit var db: Db
    private val files = ArrayList<String>()   // "kind|file", already in the app's folder
    private var handed = false

    @Suppress("DEPRECATION")
    override fun onCreate(b: Bundle?) {
        applyLook(true)
        super.onCreate(b)
        Prefs.load(this)
        val pal = Pal(this)
        sheetBackground(pal)
        db = Db.get(this)
        val col = column(dp(24)).apply { gravity = Gravity.CENTER_HORIZONTAL; layoutDirection = if (Lang.ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
        col.addView(label("Masarif", 18f, pal.ink, true))
        col.addView(label(L("Reading the receipt…", "جارٍ قراءة الوصل…"), 15f, pal.soft), lp(WRAP, WRAP, t = dp(10)))
        setContentView(col)
        if (b != null) { finish(); return }

        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: ""
        val uris = ArrayList<Uri>()
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it.take(6)) }
        else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.add(it) }
        val parts = ArrayList<Reader.Part>()
        for (u in uris) {
            val mime = contentResolver.getType(u) ?: intent.type ?: ""
            try {
                if (mime == "application/pdf" || u.toString().lowercase().endsWith(".pdf")) {
                    val name = Media.newName("pdf")
                    val f = File(Db.attDir(this), name)
                    contentResolver.openInputStream(u)?.use { input -> f.outputStream().use { input.copyTo(it) } }
                    if (f.length() in 1..8_000_000L) { files.add(Media.PDF.toString() + "|" + name); parts.add(Reader.Part(f, "application/pdf", "")) } else f.delete()
                } else {
                    val name = Media.importImage(this, u)
                    if (name != null) { files.add(Media.IMAGE.toString() + "|" + name); parts.add(Reader.Part(File(Db.attDir(this), name), "image/jpeg", "")) }
                }
            } catch (e: Exception) { }
        }
        if (text.isEmpty() && parts.isEmpty()) { say(L("Nothing that Masarif can read was shared", "لم يُشارَك ما يمكن لـ Masarif قراءته")); finish(); return }

        val now = System.currentTimeMillis()
        val key = Prefs.apiKey(this)
        val numbers = Prefs.myNumbers(this)
        val book0 = db.book()
        val groups = Match.groupNames(book0)
        val accIds = Match.accountIds(book0)
        Thread {
            var items: List<Reader.Item> = emptyList()
            var error = ""
            try {
                if (text.isNotEmpty()) items = Reader.local(text, now)                    // the SMS of Orange: read on the phone
                if (items.isEmpty() && key.isNotEmpty()) {
                    if (text.isNotEmpty()) parts.add(Reader.Part(null, "", text))
                    items = Reader.remote(key, parts, numbers, groups, now, accIds, Prefs.myName(this))
                }
            } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
            runOnUiThread { if (!isFinishing && !isDestroyed) done(items, error, text, key.isEmpty()) }
        }.start()
    }

    override fun onDestroy() {
        if (isFinishing && !handed) for (f in files) Media.delete(this, f.substringAfter('|'))
        super.onDestroy()
    }

    private fun say(text: String) { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }

    /** Opens the sheet with the files attached and, if a movement was read, its fields filled in. */
    private fun sheet(item: Reader.Item?, note: String) {
        handed = true
        val i = Intent(this, AddActivity::class.java).putStringArrayListExtra("pre_atts", files)
        if (item != null) i.putExtra("pre_json", item.json()) else if (note.isNotEmpty()) i.putExtra("pre_note", note.take(120))
        startActivity(i)
        finish()
    }

    private fun done(items: List<Reader.Item>, error: String, text: String, noKey: Boolean) {
        if (items.isEmpty()) {
            say(when {
                error.isNotEmpty() -> L("Could not read it: ", "تعذّرت القراءة: ") + error
                noKey -> L("Attached. To have receipts read for you, add your API key in Settings.", "تم الإرفاق. لقراءة الوصولات تلقائيًّا أضِف مفتاح API من الإعدادات.")
                else -> L("No movement was found in it. Fill it in by hand.", "لم يُعثر على حركة فيه. أدخِلها يدويًّا.")
            })
            if (files.isEmpty() && text.isEmpty()) finish() else sheet(null, if (files.isEmpty()) text else "")
            return
        }
        if (items.size == 1) {
            val one = items[0]
            val old = db.byRef(one.ref)
            if (old == null) {
                // No receipt of this number yet. It may still be a movement typed by hand: same amount, within a day and a half. Ask.
                val twin = db.book().let { b -> b.txs.filter { t -> t.owner == 0L && t.ref.isEmpty() && t.type == one.type && Math.abs(t.ts - one.ts) < 36 * 3_600_000L &&
                    (t.amount == one.amount || t.amount + t.fee == one.amount + one.fee || t.amount == one.amount + one.fee) }.minByOrNull { t -> Math.abs(t.ts - one.ts) }?.let { t -> b to t } }
                if (twin == null) { sheet(one, ""); return }
                val (b, t) = twin
                AlertDialog.Builder(this).setTitle(L("Is it this movement?", "هل هو وصل هذه الحركة؟"))
                    .setMessage(b.title(t) + " · " + money(t.amount) + " " + CUR + "\n" + T.full(t.ts) + "\n\n" + L("You typed a movement of the same amount. Attach the receipt to it, or record a new one?", "سجّلتَ يدويًّا حركة بالمبلغ نفسه. هل تُرفق الوصل بها أم تسجّل حركة جديدة؟"))
                    .setPositiveButton(L("Attach to it", "إرفاق بها")) { _, _ ->
                        handed = true
                        for (f in files) db.addAtt(t.id, f.substringBefore('|').toInt(), f.substringAfter('|'))
                        // The receipt knows better: its number, its fee, and the amount without the fee.
                        val fee = if (isIn(t.type)) 0L else if (one.fee > 0) one.fee else t.fee
                        db.updateTx(t.copy(ref = one.ref, fee = fee, amount = if (!isIn(t.type) && one.fee > 0 && t.amount == one.amount + one.fee) one.amount else t.amount))
                        say(L("Receipt attached", "تم إرفاق الوصل"))
                        Widget.refresh(this); finish()
                    }
                    .setNeutralButton(L("New movement", "حركة جديدة")) { _, _ -> sheet(one, "") }
                    .setNegativeButton(L("Cancel", "إلغاء")) { _, _ -> finish() }
                    .setOnCancelListener { finish() }.show()
                return
            }
            // The same receipt, or the other receipt of the same transfer: one movement, and this file joins it.
            val book = db.book()
            AlertDialog.Builder(this).setTitle(L("Already recorded", "مسجَّلة من قبل"))
                .setMessage(book.title(old) + " · " + money(old.amount) + " " + CUR + "\n" + T.full(old.ts))
                .setPositiveButton(if (files.isEmpty()) L("OK", "حسنًا") else L("Attach this receipt to it", "إرفاق هذا الوصل بها")) { _, _ ->
                    handed = true
                    for (f in files) db.addAtt(old.id, f.substringBefore('|').toInt(), f.substringAfter('|'))
                    if (old.fee == 0L && one.fee > 0 && !isIn(old.type)) db.updateTx(old.copy(fee = one.fee))
                    Widget.refresh(this); finish()
                }
                .setNegativeButton(L("Cancel", "إلغاء")) { _, _ -> finish() }
                .setOnCancelListener { finish() }.show()
            return
        }
        // A list (a screenshot of the history): choose which to record. What is already there is left unticked.
        val book = db.book()
        fun known(x: Reader.Item): Boolean = db.byRef(x.ref) != null || book.txs.any { t -> t.amount + t.fee == x.amount + x.fee && Math.abs(t.ts - x.ts) < 120_000L }
        val names = items.map { x -> (if (x.type == INC) "+ " else "− ") + money(x.amount + x.fee) + " · " + x.name.ifEmpty { x.note.ifEmpty { x.kind } } + " · " + T.date(x.ts) + " " + T.time(x.ts) }
        val on = BooleanArray(items.size) { !known(items[it]) }
        AlertDialog.Builder(this).setTitle(items.size.toString() + L(" movements found", " حركة في الصورة"))
            .setMultiChoiceItems(names.toTypedArray(), on) { _, which, checked -> on[which] = checked }
            .setPositiveButton(L("Record the ticked ones", "تسجيل المحدَّد")) { _, _ ->
                var n = 0
                val fallback = book.accounts.firstOrNull { it.id == Prefs.lastAcc(this) }?.id ?: book.accounts.firstOrNull()?.id ?: 0L
                val created = System.currentTimeMillis()
                for (i in items.indices) if (on[i]) {
                    val x = items[i]
                    val acc = Match.account(book, x.service).let { if (it == 0L) fallback else it }
                    val to = if (x.type == TRF) Match.account(book, x.toService) else 0L
                    if (x.type == TRF && (to == 0L || to == acc)) continue
                    val party = if (x.type == TRF) 0L else Match.party(book, x.name, x.phone, x.type)
                    val note = listOf(if (party == 0L) x.name else "", x.note).filter { it.isNotEmpty() }.joinToString(" · ").take(120)
                    db.insertTx(Tx(0L, x.ts, created, x.type, x.amount, if (x.type == INC) 0L else x.fee, acc, to, party, if (x.type == EXP) Match.group(book, x.group, party) else 0L, note, ref = x.ref))
                    n++
                }
                say(n.toString() + L(" movements recorded", " حركة تم تسجيلها"))
                Widget.refresh(this)
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                finish()
            }
            .setNegativeButton(L("Cancel", "إلغاء")) { _, _ -> finish() }
            .setOnCancelListener { finish() }.show()
    }
}
