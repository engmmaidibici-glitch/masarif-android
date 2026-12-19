package ci.aidibi.masarif

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.provider.MediaStore
import java.io.File
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

/** The sheet where a movement is typed: an expense, an income, or a transfer between my accounts. With extra "id": edits it. */
class AddActivity : Activity() {
    private lateinit var pal: Pal
    private lateinit var db: Db
    private lateinit var book: Book
    private var editing: Tx? = null
    private var type = EXP
    private var acc = 0L
    private var toAcc = 0L
    private var party = 0L
    private var group = 0L
    private var company = false
    private var ts = 0L

    private lateinit var amount: EditText
    private lateinit var fee: EditText
    private lateinit var note: EditText
    private lateinit var typeBox: LinearLayout
    private lateinit var accBox: LinearLayout
    private lateinit var partyBox: LinearLayout
    private lateinit var groupBox: LinearLayout
    private lateinit var kindBox: LinearLayout
    private lateinit var whenBox: LinearLayout
    private lateinit var attBox: LinearLayout
    // attachments as they stand on this sheet: "kind|file". added: files made here and not saved yet. gone: saved ones that the person took off.
    private var atts = ArrayList<String>()
    private var added = ArrayList<String>()
    private var gone = ArrayList<String>()
    private var saved = false
    // what a shared receipt brought: its reference, the name and number it gives for the other side, the balance it prints
    private var ref = ""
    private var preName = ""
    private var prePhone = ""
    private var preBalance = -1L
    private var feeAuto = true      // the fee follows the account's rule until the person types one
    private var settingFee = false
    private var recorder: MediaRecorder? = null

    private companion object { const val REQ_CAM = 21; const val REQ_PICK = 22; const val REQ_MIC = 23; const val CAM_TMP = "camera_tmp.jpg" }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Prefs.load(this)
        pal = Pal(this)
        db = Db.get(this)
        book = db.book()
        val id = intent.getLongExtra("id", 0L)
        val e = if (id > 0) db.tx(id) else null
        editing = e
        val firstAcc = book.accounts.firstOrNull { it.id == Prefs.lastAcc(this) }?.id ?: book.accounts.firstOrNull()?.id ?: 0L
        type = b?.getInt("type") ?: e?.type ?: intent.getIntExtra("type", EXP)
        acc = b?.getLong("acc") ?: e?.acc ?: firstAcc
        toAcc = b?.getLong("toAcc") ?: e?.toAcc ?: 0L
        party = b?.getLong("party") ?: e?.party ?: 0L
        group = b?.getLong("group") ?: e?.group ?: book.otherGroup
        company = b?.getBoolean("company") ?: e?.company ?: intent.getBooleanExtra("company", false)
        ts = b?.getLong("ts") ?: e?.ts ?: System.currentTimeMillis()
        atts = b?.getStringArrayList("atts") ?: ArrayList(if (e != null) db.atts(e.id).map { it.kind.toString() + "|" + it.file } else emptyList())
        added = b?.getStringArrayList("added") ?: ArrayList()
        gone = b?.getStringArrayList("gone") ?: ArrayList()
        ref = b?.getString("ref") ?: e?.ref ?: ""
        preName = b?.getString("preName") ?: ""; prePhone = b?.getString("prePhone") ?: ""; preBalance = b?.getLong("preBalance") ?: -1L
        feeAuto = b?.getBoolean("feeAuto") ?: (e == null)
        if (b == null && e == null) intent.getStringArrayListExtra("pre_atts")?.let { atts.addAll(it); added.addAll(it.map { x -> x.substringAfter('|') }) }
        build()
        if (b == null && e == null) {
            intent.getStringExtra("pre_note")?.let { note.setText(it) }
            intent.getStringExtra("pre_json")?.let { try { fill(Reader.Item.of(it)) } catch (x: Exception) { } }
        }
        if (b == null && e != null) {
            amount.setText(e.amount.toString()); note.setText(e.note)
            if (e.fee > 0) fee.setText(e.fee.toString())
        }
        if (e == null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            amount.requestFocus()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("type", type); out.putLong("acc", acc); out.putLong("toAcc", toAcc); out.putLong("party", party)
        out.putLong("group", group); out.putBoolean("company", company); out.putLong("ts", ts)
        out.putStringArrayList("atts", atts); out.putStringArrayList("added", added); out.putStringArrayList("gone", gone)
        out.putString("ref", ref); out.putString("preName", preName); out.putString("prePhone", prePhone); out.putLong("preBalance", preBalance); out.putBoolean("feeAuto", feeAuto)
    }

    /** Leaving without saving: the photos and recordings made on this sheet go with it. */
    override fun onDestroy() {
        try { recorder?.release() } catch (e: Exception) { }
        if (isFinishing && !saved) for (f in added) Media.delete(this, f)
        super.onDestroy()
    }

    private fun field(hintText: String, sp: Float, bold: Boolean): EditText = EditText(this).apply {
        hint = hintText
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(pal.ink); setHintTextColor(alpha(pal.soft, 150))
        if (bold) typeface = Typeface.DEFAULT_BOLD
        background = shape(pal.bg, dp(16).toFloat())
        setPadding(dp(16), dp(13), dp(16), dp(13))
        setSingleLine(true)
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    private fun build() {
        val col = column(dp(20)).apply { layoutDirection = if (Lang.ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
        col.addView(label(if (editing == null) L("New movement", "حركة جديدة") else L("Edit movement", "تعديل الحركة"), 19f, pal.ink, true))

        if (editing == null && Prefs.apiKey(this).isNotEmpty()) col.addView(pill("✨ " + L("Say it in a sentence", "اكتبها في جملة"), pal.accentSoft, pal.accent, 14f).apply { setOnClickListener { sentence() } }, lp(MATCH, WRAP, t = dp(12)))

        typeBox = row().apply { background = shape(pal.bg, dp(100).toFloat()); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        col.addView(typeBox, lp(MATCH, WRAP, t = dp(14)))

        val line = row()
        amount = field("0", 28f, true).apply { inputType = InputType.TYPE_CLASS_NUMBER; imeOptions = EditorInfo.IME_ACTION_NEXT }
        line.addView(amount, lp(0, WRAP, 1f))
        line.addView(label(CUR, 15f, pal.soft, true), lp(WRAP, WRAP, l = dp(12)))
        col.addView(line, lp(MATCH, WRAP, t = dp(12)))

        accBox = column(); col.addView(accBox, lp(MATCH, WRAP))
        fee = field(L("Fee taken by the operator (optional)", "رسوم العملية (اختياري)"), 15f, false).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        col.addView(fee, lp(MATCH, WRAP, t = dp(10)))
        amount.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { autoFee() }
        })
        fee.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { if (!settingFee) feeAuto = s.isNullOrBlank() }
        })
        partyBox = column(); col.addView(partyBox, lp(MATCH, WRAP))
        groupBox = column(); col.addView(groupBox, lp(MATCH, WRAP))

        note = field(L("Note (optional)", "ملاحظة (اختياري)"), 15f, false).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_DONE) { save(); true } else false }
        }
        col.addView(note, lp(MATCH, WRAP, t = dp(12)))

        kindBox = row().apply { background = shape(pal.bg, dp(100).toFloat()); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        col.addView(kindBox, lp(MATCH, WRAP, t = dp(12)))
        whenBox = row(); col.addView(whenBox, lp(MATCH, WRAP, t = dp(12)))
        attBox = column(); col.addView(attBox, lp(MATCH, WRAP))

        val buttons = row()
        if (editing != null) buttons.addView(pill(L("Delete", "حذف"), 0, pal.danger, 15f, pal.danger).apply { setOnClickListener { askDelete() } }, lp(WRAP, WRAP, r = dp(10)))
        buttons.addView(pill(L("Cancel", "إلغاء"), 0, pal.soft, 15f, pal.track).apply { setOnClickListener { finish() } }, lp(WRAP, WRAP, r = dp(10)))
        buttons.addView(pill(L("Save", "حفظ"), pal.accent, pal.onAccent, 15f).apply { setOnClickListener { save() } }, lp(0, WRAP, 1f))
        col.addView(buttons, lp(MATCH, WRAP, t = dp(18)))

        setContentView(ScrollView(this).apply { addView(col) })
        draw()
    }

    /** While the person has not typed a fee, it is what the account's rule gives: 1% from a wallet, the bank's rate from the bank, nothing for a party marked "no fee". */
    private fun autoFee() {
        if (!feeAuto || type == INC) return
        val a = parseAmount(amount.text.toString()) ?: 0L
        val f = if (type == EXP && book.party(party)?.noFee == true) 0L else book.acc(acc)?.fee(a) ?: 0L
        settingFee = true
        fee.setText(if (f > 0) f.toString() else "")
        settingFee = false
    }

    /** Fills the sheet from what a receipt, an SMS or a sentence says. The person still checks it and saves. */
    private fun fill(x: Reader.Item) {
        type = x.type
        Match.account(book, x.service).let { if (it != 0L) acc = it }
        if (type == TRF) toAcc = Match.account(book, x.toService).let { if (it == acc) 0L else it }
        ts = x.ts
        ref = x.ref
        preBalance = x.balance
        party = if (type == TRF) 0L else Match.party(book, x.name, x.phone, type)
        if (party == 0L && type != TRF) { preName = x.name; prePhone = x.phone } else { preName = ""; prePhone = if (party != 0L) x.phone else "" }
        if (type == EXP) group = Match.group(book, x.group, party)
        settingFee = true
        amount.setText(x.amount.toString())
        fee.setText(if (x.fee > 0 && type != INC) x.fee.toString() else "")
        settingFee = false
        // A receipt's own fee, even zero, is the truth; a sentence leaves it to the rule. Loading one's own card shows no fee on its receipt.
        feeAuto = x.fee == 0L && x.ref.isEmpty() && !(type == TRF && x.toService.endsWith("_card"))
        if (x.note.isNotEmpty()) note.setText(x.note)
        draw()
        autoFee()
    }

    private fun sentence() {
        val input = EditText(this).apply {
            hint = L("I paid 5000 to Ali by Wave…", "دفعت 5000 لعلي عبر Wave…")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; minLines = 2
        }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(input) }
        AlertDialog.Builder(this).setTitle(L("What did you pay or receive?", "ماذا دفعتَ أو استلمتَ؟")).setView(box)
            .setPositiveButton(L("Fill in", "تعبئة")) { _, _ ->
                val text = input.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                val key = Prefs.apiKey(this); val numbers = Prefs.myNumbers(this); val groups = Match.groupNames(book); val now = System.currentTimeMillis()
                Toast.makeText(this, L("Reading…", "جارٍ القراءة…"), Toast.LENGTH_SHORT).show()
                Thread {
                    var items: List<Reader.Item> = emptyList(); var error = ""
                    try { items = Reader.remote(key, listOf(Reader.Part(null, "", text)), numbers, groups, now) } catch (e: Exception) { error = e.message ?: "" }
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            if (items.isEmpty()) warn(L("Could not understand it", "تعذّر الفهم") + if (error.isNotEmpty()) ": $error" else "")
                            else { fill(items[0]); if (note.text.isBlank() && items[0].name.isEmpty()) note.setText(text.take(120)) }
                        }
                    }
                }.start()
            }
            .setNegativeButton(L("Cancel", "إلغاء"), null).show()
    }

    /** A segmented control: one of a few choices. */
    private fun segments(box: LinearLayout, names: List<String>, selected: Int, tone: (Int) -> Int, pick: (Int) -> Unit) {
        box.removeAllViews()
        names.forEachIndexed { i, name ->
            val on = i == selected
            box.addView(pill(name, if (on) tone(i) else 0, if (on) inkOn(tone(i)) else pal.soft, 14f).apply {
                setPadding(dp(6), dp(10), dp(6), dp(10)); setOnClickListener { pick(i) }
            }, lp(0, WRAP, 1f))
        }
    }

    /** A titled line of chips that scrolls sideways. A chip is (id, name, colour). */
    private fun chips(box: LinearLayout, title: String, items: List<Triple<Long, String, Int>>, selected: Long, extra: TextView?, pick: (Long) -> Unit) {
        box.addView(label(title, 12.5f, pal.soft, true), lp(WRAP, WRAP, t = dp(12), b = dp(6)))
        val line = row()
        if (extra != null) line.addView(extra, lp(WRAP, WRAP, r = dp(8)))
        for ((id, name, color) in items) {
            val on = id == selected
            line.addView(pill(name, if (on) color else 0, if (on) inkOn(color) else pal.ink, 13.5f, if (on) 0 else color).apply {
                setPadding(dp(14), dp(9), dp(14), dp(9)); setOnClickListener { pick(id) }
            }, lp(WRAP, WRAP, r = dp(8)))
        }
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(line) }, lp(MATCH, WRAP))
    }

    private fun draw() {
        segments(typeBox, listOf(L("Expense", "مصروف"), L("Income", "وارد"), L("Transfer", "تحويل")), type,
            { i -> if (i == INC) pal.plus else if (i == TRF) pal.company else pal.accent }) { i -> type = i; draw() }

        val accounts = book.accounts.map { Triple(it.id, it.label, it.color) }
        accBox.removeAllViews()
        val accTitle = when (type) { INC -> L("Received on", "استلمته على"); TRF -> L("From my account", "من حسابي"); else -> L("Paid from", "دفعته من") }
        chips(accBox, accTitle, accounts, acc, null) { picked -> acc = picked; draw(); autoFee() }
        if (type == TRF) chips(accBox, L("To my account", "إلى حسابي"), accounts.filter { it.first != acc }, toAcc, null) { picked -> toAcc = picked; draw() }
        fee.visibility = if (type == INC) View.GONE else View.VISIBLE

        partyBox.removeAllViews()
        if (party != 0L && book.partiesFor(type).none { it.id == party }) party = 0L
        if (type != TRF && party == 0L && (preName.isNotEmpty() || prePhone.isNotEmpty()))
            partyBox.addView(label(L("On the receipt: ", "في الوصل: ") + listOf(preName, prePhone).filter { it.isNotEmpty() }.joinToString(" · ") + L(". Choose who it is, or tap New.", ". اختر الجهة أو اضغط «جديدة»."), 13f, pal.warn, true, 3), lp(WRAP, WRAP, t = dp(12)))
        if (type != TRF) {
            val add = pill("+ " + L("New", "جديدة"), pal.accentSoft, pal.accent, 13.5f).apply { setPadding(dp(14), dp(9), dp(14), dp(9)); setOnClickListener { newParty() } }
            chips(partyBox, if (type == INC) L("From whom", "من أيّ جهة") else L("To whom", "إلى أيّ جهة"),
                book.partiesFor(type).map { Triple(it.id, it.name, book.groupColor(it.group)) }, party, add) { picked ->
                if (party == picked) party = 0L else {
                    party = picked
                    val g = book.party(picked)?.group ?: 0L
                    if (g != 0L) group = g
                    // The party remembers: the account it was last paid from, and that amount as a hint.
                    val last = book.txs.firstOrNull { it.party == picked && it.type == type }
                    if (last != null && editing == null && ref.isEmpty()) { if (book.acc(last.acc) != null) acc = last.acc; amount.hint = last.amount.toString() }
                }
                draw(); autoFee()
            }
        }
        groupBox.removeAllViews()
        if (type == EXP) chips(groupBox, L("Group", "التصنيف"), book.groups.filter { it.id != book.feeGroup }.map { Triple(it.id, it.label, it.color) }, group, null) { picked -> group = picked; draw() }

        kindBox.visibility = if (type == EXP) View.VISIBLE else View.GONE
        segments(kindBox, listOf(L("Personal", "شخصي"), L("For the company", "عن الشركة")), if (company) 1 else 0, { i -> if (i == 1) pal.company else pal.accent }) { i -> company = i == 1; draw() }

        whenBox.removeAllViews()
        val now = System.currentTimeMillis()
        val d = T.dayStart(ts); val today = T.dayStart(now)
        val day = when (d) {
            today -> L("Today", "اليوم")
            T.addDays(today, -1) -> L("Yesterday", "أمس")
            else -> T.date(ts) + " " + Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)
        }
        whenBox.addView(pill("📅  $day", pal.bg, pal.ink, 14f).apply { setOnClickListener { pickDate() } }, lp(WRAP, WRAP, r = dp(8)))
        whenBox.addView(pill("🕒  " + T.time(ts), pal.bg, pal.ink, 14f).apply { setOnClickListener { pickTime() } }, lp(WRAP, WRAP))
        drawAtts()
    }

    // ---------- attachments: an invoice photo, a picture from the gallery, a voice note ----------

    private fun drawAtts() {
        attBox.removeAllViews()
        attBox.addView(label(L("Attachments", "المرفقات"), 12.5f, pal.soft, true), lp(WRAP, WRAP, t = dp(14), b = dp(6)))
        val tools = row()
        fun tool(text: String, click: () -> Unit) = tools.addView(pill(text, pal.accentSoft, pal.accent, 13.5f).apply { setPadding(dp(12), dp(9), dp(12), dp(9)); setOnClickListener { click() } }, lp(0, WRAP, 1f, r = dp(6)))
        tool("📷 " + L("Camera", "الكاميرا")) { camera() }
        tool("🖼 " + L("Picture", "صورة")) { pickImages() }
        tool("🎙 " + L("Voice", "صوت")) { record() }
        attBox.addView(tools, lp(MATCH, WRAP))
        var photos = 0; var voices = 0
        for (entry in atts) {
            val kind = entry.substringBefore('|').toInt(); val file = entry.substringAfter('|')
            val r = row().apply { setPadding(0, dp(8), 0, 0) }
            r.addView(pill(Media.label(kind, if (kind == Media.AUDIO) ++voices else ++photos), pal.bg, pal.ink, 14f).apply {
                setPadding(dp(14), dp(10), dp(14), dp(10)); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setOnClickListener { show(file) }
            }, lp(0, WRAP, 1f))
            r.addView(pill("✕", 0, pal.danger, 14f, pal.danger).apply {
                setPadding(dp(14), dp(10), dp(14), dp(10)); contentDescription = L("Remove", "إزالة")
                setOnClickListener {
                    atts.remove(entry)
                    if (added.remove(file)) Media.delete(this@AddActivity, file) else gone.add(file)
                    drawAtts()
                }
            }, lp(WRAP, WRAP, l = dp(8)))
            attBox.addView(r)
        }
    }

    /** Opens a photo in the gallery app, or plays a voice note in the player, for this one look. */
    private fun show(file: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FilesProvider.uri("att", file), FilesProvider.mime(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) { warn(L("No app on this phone can open it", "لا يوجد تطبيق على الهاتف لفتحه")) }
    }

    private fun camera() {
        try {
            val tmp = File(Db.attDir(this), CAM_TMP); tmp.delete(); tmp.createNewFile()
            val uri = FilesProvider.uri("att", CAM_TMP)
            val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            i.clipData = ClipData.newRawUri("photo", uri)
            startActivityForResult(i, REQ_CAM)
        } catch (e: Exception) { warn(L("The camera could not be opened", "تعذّر فتح الكاميرا")) }
    }

    private fun pickImages() {
        try {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_PICK)
        } catch (e: Exception) { warn(L("No gallery app on this phone", "لا يوجد تطبيق معرض على الهاتف")) }
    }

    private fun attach(kind: Int, file: String?) {
        if (file == null) { warn(L("That picture could not be read", "تعذّرت قراءة الصورة")); return }
        atts.add("$kind|$file"); added.add(file)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQ_CAM -> { val tmp = File(Db.attDir(this), CAM_TMP); attach(Media.IMAGE, Media.importImage(this, tmp)); tmp.delete() }
            REQ_PICK -> {
                val clip = data?.clipData
                if (clip != null) for (i in 0 until Math.min(clip.itemCount, 10)) attach(Media.IMAGE, Media.importImage(this, clip.getItemAt(i).uri))
                else data?.data?.let { attach(Media.IMAGE, Media.importImage(this, it)) }
            }
        }
        drawAtts()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) { if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) record() else warn(L("Without the microphone, no voice note", "لا يمكن التسجيل الصوتي دون إذن الميكروفون")) }
    }

    /** Records until Stop is pressed. The note is a small .m4a file. */
    private fun record() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC); return }
        val name = Media.newName("m4a")
        val file = File(Db.attDir(this), name)
        try {
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(48000); r.setAudioSamplingRate(22050)
            r.setOutputFile(file.absolutePath)
            r.prepare(); r.start()
            recorder = r
        } catch (e: Exception) {
            try { recorder?.release() } catch (x: Exception) { }
            recorder = null; file.delete()
            warn(L("Recording could not start", "تعذّر بدء التسجيل")); return
        }
        fun end(keep: Boolean) {
            val ok = try { recorder?.stop(); true } catch (e: Exception) { false }
            try { recorder?.release() } catch (e: Exception) { }
            recorder = null
            if (keep && ok && file.length() > 0) { attach(Media.AUDIO, name); drawAtts() } else file.delete()
        }
        AlertDialog.Builder(this).setTitle("🎙 " + L("Recording…", "جارٍ التسجيل…")).setMessage(L("Speak now, then press Stop.", "تحدَّث الآن ثم اضغط «إيقاف»."))
            .setCancelable(false)
            .setPositiveButton(L("Stop and keep", "إيقاف وحفظ")) { _, _ -> end(true) }
            .setNegativeButton(L("Discard", "تجاهل")) { _, _ -> end(false) }.show()
    }

    private fun newParty() {
        val income = type == INC
        val input = EditText(this).apply { setText(preName); hint = if (income) L("Who pays me: employer, a person…", "من يدفع لي: جهة العمل، شخص…") else L("Name: Ali, CIE, Netflix…", "الاسم: علي، CIE، Netflix…"); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(input) }
        AlertDialog.Builder(this).setTitle(if (income) L("New source of income", "مصدر وارد جديد") else L("New party", "جهة جديدة")).setView(box)
            .setPositiveButton(if (income) L("Save", "حفظ") else L("Next", "التالي")) { _, _ ->
                val name = input.text.toString().trim().take(40)
                if (name.isNotEmpty() && income) {
                    // A source of income needs no spending group.
                    party = db.saveParty(0L, name, book.otherGroup, 2)
                    book = db.book()
                    draw()
                } else if (name.isNotEmpty()) {
                    val groups = book.groups.filter { it.id != book.feeGroup }
                    AlertDialog.Builder(this).setTitle(L("Group of ", "تصنيف ") + name)
                        .setItems(groups.map { it.label }.toTypedArray()) { _, which ->
                            party = db.saveParty(0L, name, groups[which].id, 1)
                            group = groups[which].id
                            book = db.book()
                            draw()
                        }.show()
                }
            }
            .setNegativeButton(L("Cancel", "إلغاء"), null).show()
    }

    private fun pickDate() {
        val c = Calendar.getInstance().apply { timeInMillis = ts }
        DatePickerDialog(this, { _, y, m, d ->
            ts = Calendar.getInstance().apply { timeInMillis = ts; set(Calendar.YEAR, y); set(Calendar.MONTH, m); set(Calendar.DAY_OF_MONTH, d) }.timeInMillis
            draw()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply { datePicker.maxDate = System.currentTimeMillis() }.show()
    }

    private fun pickTime() {
        val c = Calendar.getInstance().apply { timeInMillis = ts }
        TimePickerDialog(this, { _, h, m ->
            ts = Calendar.getInstance().apply { timeInMillis = ts; set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0) }.timeInMillis
            draw()
        }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show()
    }

    private fun askDelete() {
        val e = editing ?: return
        AlertDialog.Builder(this).setTitle(L("Delete this movement?", "حذف هذه الحركة؟"))
            .setMessage(book.title(e) + " · " + money(e.amount) + " " + CUR)
            .setPositiveButton(L("Delete", "حذف")) { _, _ -> db.deleteTx(e.id); for (f in added) Media.delete(this, f); saved = true; Widget.refresh(this); finish() }
            .setNegativeButton(L("Cancel", "إلغاء"), null).show()
    }

    private fun warn(text: String) { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }

    private fun save() {
        val a = parseAmount(amount.text.toString())
        if (a == null) { amount.error = L("Type the amount", "اكتب المبلغ"); amount.requestFocus(); return }
        if (book.acc(acc) == null) { warn(L("Choose the account", "اختر الحساب")); return }
        if (type == TRF && (toAcc == 0L || toAcc == acc || book.acc(toAcc) == null)) { warn(L("Choose the account that receives", "اختر الحساب المستلِم")); return }
        val f = if (type == INC || fee.text.isBlank()) 0L else (parseAmount(fee.text.toString()) ?: 0L)
        val now = System.currentTimeMillis()
        val old = editing
        // Nothing leaves an account that does not hold it. What this same movement took before counts as still there.
        if (type != INC) {
            val back = if (old != null && old.type != INC && old.acc == acc) old.amount + old.fee else 0L
            val had = book.balance(acc) + back
            if (a + f > had) {
                val name = book.accName(acc)
                AlertDialog.Builder(this).setTitle(L("Not enough on ", "الرصيد غير كافٍ في ") + name)
                    .setMessage((if (Session.visible(this)) L("Available: ", "المتوفر: ") + money(Math.max(0L, had)) + " $CUR\n" + L("Needed: ", "المطلوب: ") + money(a + f) + " $CUR\n\n" else "") +
                        L("Record the income or the transfer that filled this account first, or set its opening balance in Settings.", "سجِّل أولًا الوارد أو التحويل الذي غذّى هذا الحساب، أو حدِّد رصيده الافتتاحي من الإعدادات."))
                    .setPositiveButton(L("OK", "حسنًا"), null).show()
                return
            }
        }
        val text = note.text.toString().trim().replace(Regex("\\s+"), " ").take(120)
        val isCompany = type == EXP && company
        // An expense that stops being a company expense loses its reimbursement.
        var keep = old
        if (old != null && old.reimbursed && !isCompany) { db.unReimburse(old); keep = old.copy(reimbursed = false, reimbTs = 0L, reimbTx = 0L) }
        val t = Tx(old?.id ?: 0L, ts, old?.created ?: now, type, a, f, acc, if (type == TRF) toAcc else 0L, if (type == TRF) 0L else party, if (type == EXP) group else 0L, text,
            isCompany, keep?.reimbursed ?: false, keep?.reimbTs ?: 0L, keep?.reimbTx ?: 0L, ref = ref)
        // The number on the receipt now belongs to the party that was chosen: next time it is found by itself.
        if (type != TRF && party != 0L && prePhone.isNotEmpty()) book.party(party)?.let { p -> if (!p.hasPhone(prePhone)) db.setPartyPhones(p.id, (p.phones + " " + prePhone).trim()) }
        val before = Summary(db.book(), now).month
        val id = if (old == null) db.insertTx(t) else { db.updateTx(t); old.id }
        // attachments follow the movement: the new ones are filed, the removed ones deleted
        saved = true
        if (old != null) for (a in db.atts(old.id)) if (a.file in gone) db.deleteAtt(a)
        for (entry in atts) { val file = entry.substringAfter('|'); if (file in added) db.addAtt(id, entry.substringBefore('|').toInt(), file) }
        Prefs.setLastAcc(this, acc)
        val after = Summary(db.book(), now).month
        val budget = Prefs.budget(this)
        val message = when {
            budget > 0 && before <= budget && after > budget -> "⚠️ " + L("You passed the monthly budget by ", "تجاوزتَ الميزانية الشهرية بمقدار ") + money(after - budget)
            budget > 0 && before * 10 < budget * 8 && after * 10 >= budget * 8 -> "⚠️ " + L("80% of the monthly budget is spent. Left: ", "أنفقتَ 80% من الميزانية الشهرية. المتبقي: ") + money(budget - after)
            else -> L("Saved", "تم الحفظ") + " · " + money(a) + " · " + book.title(t)
        }
        Toast.makeText(this, message, if (message.startsWith("⚠️")) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        Widget.refresh(this)
        // The receipt printed the balance that was left: if the app's own figure differs, offer to set it right.
        val mine = db.book().balance(acc)
        if (old == null && preBalance >= 0 && type != INC && now - ts < 20 * 60_000L && mine != preBalance) {
            val a0 = book.acc(acc)
            AlertDialog.Builder(this).setTitle(L("Balance of ", "رصيد ") + book.accName(acc))
                .setMessage(L("The receipt says ", "بحسب الوصل: ") + money(preBalance) + " $CUR\n" + L("The app has ", "في التطبيق: ") + money(mine) + " $CUR\n\n" + L("Set the app to the receipt's balance?", "هل تريد ضبط التطبيق على رصيد الوصل؟"))
                .setPositiveButton(L("Set it", "ضبط")) { _, _ -> if (a0 != null) db.setOpening(a0.id, a0.opening + (preBalance - mine)); Widget.refresh(this); finish() }
                .setNegativeButton(L("Leave it", "اتركه")) { _, _ -> finish() }
                .setOnCancelListener { finish() }.show()
            return
        }
        finish()
    }
}
