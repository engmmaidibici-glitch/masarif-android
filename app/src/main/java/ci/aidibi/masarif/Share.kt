package ci.aidibi.masarif

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Two files leave the app.
 * 1. The export: one .zip with the Excel workbook and every invoice photo and voice note, named after its movement.
 * 2. The family file (.masarif): what a son or daughter sends to a parent. The parent's app opens it and files
 *    those movements under the sender's name, apart from the parent's own money. Nothing goes the other way.
 */
object Share {
    private const val MARK = "masarif-share.json"
    private val SAFE = Regex("[A-Za-z0-9._-]+")

    private fun put(z: ZipOutputStream, name: String, f: File) { z.putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }

    /** The name an attachment takes in the export: T00042_2026-12-18_1.jpg, so files sort by movement and date. */
    fun exportNames(book: Book, atts: List<Att>): Map<Long, List<Pair<Att, String>>> {
        val byId = (book.txs + book.shared).associateBy { it.id }
        return atts.groupBy { it.tx }.mapValues { (id, list) ->
            val day = byId[id]?.let { T.iso(it.ts) } ?: "0000-00-00"
            list.mapIndexed { i, a -> a to String.format(java.util.Locale.US, "T%05d_%s_%d.%s", id, day, i + 1, a.file.substringAfterLast('.', "bin")) }
        }
    }

    fun writeExport(ctx: Context, db: Db, now: Long, out: OutputStream) {
        val book = db.book()
        val names = exportNames(book, db.allAtts().filter { a -> book.txs.any { it.id == a.tx } })
        val folder = L("Invoices", "الفواتير")
        val xlsx = File(FilesProvider.shareDir(ctx), "export.xlsx")
        xlsx.outputStream().use { Xlsx.write(book, now, it, names.mapValues { (_, l) -> l.map { p -> p.second } }) }
        ZipOutputStream(out).use { z ->
            put(z, "Masarif_" + T.iso(now) + ".xlsx", xlsx)
            for ((_, list) in names) for ((a, name) in list) { val f = File(Db.attDir(ctx), a.file); if (f.exists()) put(z, "$folder/$name", f) }
        }
        xlsx.delete()
    }

    /** Builds the family file. newOnly: photos and voice notes added since the last send; the movements themselves always go whole, they are small. */
    fun buildFamilyFile(ctx: Context, db: Db, newOnly: Boolean, now: Long): File {
        val book = db.book()
        val since = if (newOnly) Prefs.lastShare(ctx) else 0L
        val atts = db.allAtts().groupBy { it.tx }
        val arr = JSONArray()
        val files = ArrayList<File>()
        for (t in book.txs) {
            val o = JSONObject().put("id", t.id).put("ts", t.ts).put("created", t.created).put("type", t.type).put("amount", t.amount).put("fee", t.fee)
                .put("acc", book.accName(t.acc)).put("to", if (t.type == TRF) book.accName(t.toAcc) else "").put("party", book.party(t.party)?.name ?: "")
                .put("group", if (t.type == EXP) book.groupName(t.group) else "").put("color", if (t.type == EXP) book.groupColor(t.group) else 0).put("note", t.note).put("company", t.company)
            val list = JSONArray()
            for (a in atts[t.id] ?: emptyList()) {
                list.put(JSONObject().put("f", a.file).put("k", a.kind))
                val f = File(Db.attDir(ctx), a.file)
                if (f.exists() && f.lastModified() > since) files.add(f)
            }
            arr.put(o.put("atts", list))
        }
        val name = Prefs.shareName(ctx)
        val root = JSONObject().put("app", "masarif-share").put("version", 1).put("uid", Prefs.uid(ctx)).put("name", name).put("sent", now).put("tx", arr)
        val dir = FilesProvider.shareDir(ctx)
        dir.listFiles()?.forEach { if (it.name.endsWith(".masarif")) it.delete() }
        val out = File(dir, "Masarif_" + name.replace(Regex("[^\\p{L}\\p{N}]+"), "_").ifEmpty { "family" } + "_" + T.iso(now) + ".masarif")
        ZipOutputStream(out.outputStream()).use { z ->
            z.putNextEntry(ZipEntry(MARK)); z.write(root.toString().toByteArray(Charsets.UTF_8)); z.closeEntry()
            for (f in files) put(z, "att/" + f.name, f)
        }
        return out
    }

    /** A family file that was opened, not yet filed. */
    class Incoming(val file: File, val root: JSONObject) {
        val uid: String = root.getString("uid")
        val name: String = root.optString("name").ifEmpty { "?" }
        val count: Int = root.getJSONArray("tx").length()
    }

    /** Reads what was tapped in WhatsApp or a file manager. Null when it is not a family file of this app. */
    fun open(ctx: Context, uri: Uri): Incoming? {
        return try {
            val tmp = File(ctx.cacheDir, "incoming.masarif")
            ctx.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: return null
            val root = ZipFile(tmp).use { z ->
                val e = z.getEntry(MARK) ?: return null
                JSONObject(z.getInputStream(e).bufferedReader(Charsets.UTF_8).use { it.readText() })
            }
            if (root.optString("app") != "masarif-share") null else Incoming(tmp, root)
        } catch (e: Exception) { null }
    }

    class Result(val member: Long, val added: Int, val updated: Int, val removed: Int, val files: Int)

    /**
     * Files the movements of a member: new ones are added, changed ones corrected, and what the sender deleted goes here too,
     * so the list is always the sender's list as of the last file. Sending the same file twice changes nothing.
     */
    fun file(ctx: Context, db: Db, inc: Incoming, partyId: Long): Result {
        val book = db.book()
        val old = book.members.firstOrNull { it.uid == inc.uid }
        val sent = inc.root.optLong("sent", System.currentTimeMillis())
        val member = db.saveMember(old?.id ?: 0L, inc.uid, inc.name, old?.party ?: partyId, sent)
        val have = book.shared.filter { it.owner == member }.associateBy { it.rid }
        val arr = inc.root.getJSONArray("tx")
        val seen = HashSet<Long>()
        var added = 0; var updated = 0; var files = 0
        val dir = Db.attDir(ctx)
        ZipFile(inc.file).use { z ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val rid = o.getLong("id")
                seen.add(rid)
                val was = have[rid]
                val t = Tx(was?.id ?: 0L, o.getLong("ts"), o.optLong("created", o.getLong("ts")), o.getInt("type"), o.getLong("amount"), o.optLong("fee"), 0L, note = o.optString("note"),
                    company = o.optBoolean("company"), owner = member, rid = rid, xAcc = o.optString("acc"), xTo = o.optString("to"), xParty = o.optString("party"), xGroup = o.optString("group"), xColor = o.optInt("color"))
                val id = if (was == null) { added++; db.insertTx(t) } else { if (was != t) { updated++; db.updateTx(t) }; was.id }
                // attachments: keep what the sender still has, take the files that came in this zip
                val list = o.optJSONArray("atts") ?: JSONArray()
                val wanted = HashSet<String>()
                val mine = db.atts(id)
                for (k in 0 until list.length()) {
                    val a = list.getJSONObject(k)
                    val f = a.optString("f")
                    if (!SAFE.matches(f)) continue
                    val local = "m" + member + "_" + f
                    wanted.add(local)
                    val target = File(dir, local)
                    val entry = z.getEntry("att/$f")
                    if (entry != null && !target.exists()) { z.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }; files++ }
                    if (target.exists() && mine.none { it.file == local }) db.addAtt(id, a.optInt("k"), local)
                }
                for (a in mine) if (a.file !in wanted) db.deleteAtt(a)
            }
        }
        var removed = 0
        for ((rid, t) in have) if (rid !in seen) { db.deleteTx(t.id); removed++ }
        inc.file.delete()
        return Result(member, added, updated, removed, files)
    }
}
