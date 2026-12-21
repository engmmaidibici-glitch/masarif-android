package ci.aidibi.masarif

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.ClipData
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var pal: Pal
    private lateinit var db: Db
    private lateinit var content: FrameLayout
    private lateinit var nav: LinearLayout
    private lateinit var book: Book
    private var tab = 0
    private var now = 0L
    private val sel = HashSet<Long>()   // ticked on the company screen
    private var statsYm = 0
    private var statsKind = 0           // 0 all, 1 personal, 2 company
    private var sPeriod = 6             // the period of the Stats screen: same codes as fPeriod
    private var sFrom = 0L
    private var sTo = 0L
    private var chartKind = 0           // 0 bars, 1 running total, 2 shares
    // the filter of the Movements screen
    private var fPeriod = 2             // 0 today, 1 week, 2 month, 3 last month, 4 year, 5 all, 6 the month fYm, 7 from fFrom to fTo
    private var fFrom = 0L
    private var fTo = 0L
    private var fYm = 0
    private var fType = -1
    private var fAcc = 0L
    private var fParty = 0L
    private var fGroup = 0L
    private var fKind = 0
    private var fText = ""
    private var txBox: LinearLayout? = null
    private var pendingRestore: String? = null
    private var viewMember = 0L        // on the Movements screen: 0 my own, else the family member whose movements show

    private companion object { const val REQ_XLSX = 11; const val REQ_BACKUP = 12; const val REQ_RESTORE = 13; const val REQ_ZIP = 14; const val HIDDEN = "••••" }

    override fun onCreate(b: Bundle?) {
        applyLook(false)
        super.onCreate(b)
        Prefs.load(this)
        pal = Pal(this)
        db = Db.get(this)
        book = db.book()
        tab = b?.getInt("tab") ?: 0
        statsYm = b?.getInt("ym") ?: T.ym(System.currentTimeMillis())
        fYm = statsYm
        build()
        if (b == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) { super.onNewIntent(intent); handleIntent(intent) }

    // ---------- family: a file that a son or daughter sent opens here ----------

    private fun handleIntent(i: Intent?) {
        if (i == null || i.action != Intent.ACTION_VIEW) return
        val uri = i.data ?: return
        setIntent(Intent(this, MainActivity::class.java))   // so a rotation does not open the file again
        val inc = Share.open(this, uri)
        if (inc == null) { toast(L("This is not a Masarif family file", "هذا ليس ملف مشاركة من Masarif")); return }
        if (inc.uid == Prefs.uid(this)) { toast(L("This file was made on this phone: send it to the parent.", "هذا الملف صادر من هذا الهاتف: أرسِله إلى الوالد.")); return }
        book = db.book()
        fun run(party: Long) {
            try {
                val r = Share.file(this, db, inc, party)
                viewMember = r.member; clearFilter(); fPeriod = 5; tab = 1
                reload()
                AlertDialog.Builder(this).setTitle(inc.name)
                    .setMessage(r.added.toString() + L(" new movements", " حركة جديدة") + "\n" + r.updated + L(" corrected", " حركة معدَّلة") + "\n" + r.removed + L(" removed by the sender", " حركة حذفها المرسِل") + "\n" + r.files + L(" photos and voice notes", " صورة وتسجيل صوتي"))
                    .setPositiveButton(L("OK", "حسنًا"), null).show()
            } catch (e: Exception) { toast(L("The file could not be read: ", "تعذّرت قراءة الملف: ") + (e.message ?: "")) }
        }
        val known = book.members.firstOrNull { it.uid == inc.uid }
        if (known != null) { run(known.party); return }
        // First file from this person: who are they among my parties? What I give them then shows beside what they spent.
        val ps = book.parties.filter { it.dir != 2 }
        AlertDialog.Builder(this).setTitle(L("A file from ", "ملف من ") + inc.name + " · " + inc.count + L(" movements", " حركة"))
            .setItems((listOf(L("New party named ", "جهة جديدة باسم ") + inc.name) + ps.map { L("It is: ", "هو: ") + it.name }).toTypedArray()) { _, which ->
                if (which == 0) run(db.saveParty(0L, inc.name.take(40), book.groups.firstOrNull { it.key == "family" }?.id ?: book.otherGroup, 1)) else run(ps[which - 1].id)
            }
            .setNegativeButton(L("Cancel", "إلغاء"), null).show()
    }

    private fun sendFamily() {
        if (book.txs.isEmpty()) { toast(L("Nothing to send yet", "لا يوجد ما يُرسَل بعد")); return }
        if (Prefs.shareName(this).isEmpty()) {
            askText(L("Your name, as the receiver will see it", "اسمك كما سيظهر عند المستلِم"), L("Name", "الاسم"), "", false) { name -> if (name.isNotEmpty()) { Prefs.setShareName(this, name.take(30)); sendFamily() } }
            return
        }
        val first = Prefs.lastShare(this) == 0L
        fun send(newOnly: Boolean) {
            try {
                val t = System.currentTimeMillis()
                val f = Share.buildFamilyFile(this, db, newOnly, t)
                Prefs.setLastShare(this, t)
                val uri = FilesProvider.uri("share", f.name)
                val i = Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                i.clipData = ClipData.newRawUri(f.name, uri)
                startActivity(Intent.createChooser(i, L("Send to the parent", "إرسال إلى الوالد")))
            } catch (e: Exception) { toast(L("The file could not be made: ", "تعذّر إنشاء الملف: ") + (e.message ?: "")) }
        }
        if (first) send(false)
        else choose(L("What to send?", "ماذا تريد أن ترسل؟"), listOf(L("What is new since the last send (smaller file)", "الجديد منذ آخر إرسال (ملف أصغر)"), L("Everything, with every photo and voice note", "كل شيء مع كل الصور والتسجيلات"))) { send(it == 0) }
    }

    private fun openAtt(file: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FilesProvider.uri("att", file), FilesProvider.mime(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) { toast(L("No app on this phone can open it", "لا يوجد تطبيق على الهاتف لفتحه")) }
    }

    /** A movement that came from a family member: everything about it, read only, with its photos and voice notes to open. */
    private fun detail(t: Tx) {
        val atts = db.atts(t.id)
        val lines = ArrayList<String>()
        lines.add(L("Amount: ", "المبلغ: ") + money(t.amount) + " " + CUR + if (t.fee > 0) " + " + L("fee ", "رسوم ") + money(t.fee) else "")
        lines.add(L("When: ", "الوقت: ") + T.full(t.ts))
        if (t.xAcc.isNotEmpty()) lines.add(L("Account: ", "الحساب: ") + t.xAcc + if (t.type == TRF) L(" → ", " ← ") + t.xTo else "")
        if (t.type == EXP) lines.add(L("Group: ", "التصنيف: ") + book.groupNameOf(t))
        if (t.note.isNotEmpty()) lines.add(L("Note: ", "ملاحظة: ") + t.note)
        lines.add(L("Recorded: ", "سُجِّلت: ") + T.full(t.created))
        val info = lines.size
        var photos = 0; var voices = 0
        for (a in atts) lines.add(Media.label(a.kind, if (a.kind == Media.AUDIO) ++voices else ++photos) + "  ›")
        AlertDialog.Builder(this).setTitle(book.title(t))
            .setItems(lines.toTypedArray()) { _, which -> if (which >= info) openAtt(atts[which - info].file) }
            .setPositiveButton(L("Close", "إغلاق"), null).show()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab); out.putInt("ym", statsYm) }

    override fun onResume() {
        super.onResume()
        // Balances close again a minute after the app is left.
        if (Session.open && System.currentTimeMillis() > Session.until) Session.open = false
        Session.until = Long.MAX_VALUE
        reload()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) Session.until = System.currentTimeMillis() + 60_000L
    }

    private fun reload() {
        book = db.book()
        sel.retainAll(book.txs.filter { it.type == EXP && it.company && !it.reimbursed }.map { it.id }.toSet())
        render()
        Widget.refresh(this)
    }

    private fun visible(): Boolean = Session.visible(this)
    private fun secret(v: Long): String = if (visible()) money(v) else HIDDEN

    /** Asks for the fingerprint (or the phone's own lock), then shows balances and income. */
    private fun unlock(then: (() -> Unit)? = null) {
        if (visible()) { then?.invoke(); return }
        fun opened() { Session.open = true; Session.until = Long.MAX_VALUE; render(); then?.invoke() }
        try {
            val b = BiometricPrompt.Builder(this).setTitle(L("Show balances", "إظهار الأرصدة")).setSubtitle(L("Confirm that it is you", "أكِّد هويتك"))
            if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            else { @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true) }
            b.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { opened() }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    // A phone with no screen lock at all cannot protect anything: say so, and open.
                    if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL || errorCode == BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT) {
                        toast(L("This phone has no screen lock, so balances cannot be protected.", "لا يوجد قفل شاشة على هذا الهاتف، لذا لا يمكن حماية الأرصدة."))
                        opened()
                    }
                }
            })
        } catch (e: Exception) {
            toast(L("The fingerprint check is not available: ", "التحقق بالبصمة غير متاح: ") + (e.message ?: ""))
        }
    }

    private fun build() {
        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.card
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (pal.night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val root = column().apply {
            setBackgroundColor(pal.bg)
            layoutDirection = if (Lang.ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        val frame = FrameLayout(this)
        content = FrameLayout(this)
        frame.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(frame, lp(MATCH, 0, 1f))
        nav = row().apply { setBackgroundColor(pal.card); setPadding(dp(2), dp(6), dp(2), dp(8)) }
        root.addView(nav, lp(MATCH, WRAP))
        setContentView(root)
    }

    /** The tabs passed through, so Back returns to where the person was before it leaves the app. */
    private val trail = ArrayList<Int>()

    private fun go(t: Int) {
        if (t != tab) { trail.remove(Integer.valueOf(t)); trail.add(tab); if (trail.size > 8) trail.removeAt(0) }
        tab = t; render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (trail.isNotEmpty()) { tab = trail.removeAt(trail.size - 1); render() }
        else if (tab != 0) { tab = 0; render() }
        else super.onBackPressed()
    }

    private fun renderNav() {
        nav.removeAllViews()
        fun item(i: Int, iconRes: Int, name: String) {
            val on = i == tab
            val v = column().apply { gravity = Gravity.CENTER_HORIZONTAL; isClickable = true; setOnClickListener { go(i) }; setPadding(0, dp(6), 0, dp(2)) }
            v.addView(icon(iconRes, if (on) pal.accent else pal.soft, 22), lp(dp(22), dp(22)))
            v.addView(label(name, 11.5f, if (on) pal.accent else pal.soft, on).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER; gravity = Gravity.CENTER }, lp(MATCH, WRAP, t = dp(4)))
            nav.addView(v, lp(0, WRAP, 1f))
        }
        item(0, R.drawable.ic_home, L("Home", "الرئيسية"))
        item(1, R.drawable.ic_list, L("List", "الحركات"))
        val add = FrameLayout(this).apply {
            background = shape(pal.accent, dp(28).toFloat()); isClickable = true; contentDescription = L("Add a movement", "إضافة حركة")
            setOnClickListener { startActivity(Intent(this@MainActivity, AddActivity::class.java)) }
            addView(icon(R.drawable.ic_plus, pal.onAccent, 24), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }
        nav.addView(add, lp(dp(56), dp(56), l = dp(6), r = dp(6)))
        item(3, R.drawable.ic_people, L("Debts", "الديون"))
        item(2, R.drawable.ic_chart, L("Stats", "الإحصاءات"))
    }

    private fun render() {
        now = System.currentTimeMillis()
        content.removeAllViews()
        txBox = null
        val col = column().apply { setPadding(dp(16), dp(18), dp(16), dp(28)) }
        when (tab) { 0 -> home(col); 1 -> movements(col); 2 -> stats(col); 3 -> debts(col); else -> settings(col) }
        // On a wide screen (an unfolded Fold, a tablet, landscape) the column stays readable and centred.
        val wide = resources.displayMetrics.widthPixels > dp(680)
        content.addView(ScrollView(this).apply {
            addView(col, FrameLayout.LayoutParams(if (wide) dp(640) else MATCH, WRAP, Gravity.CENTER_HORIZONTAL))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        renderNav()
    }

    // ---------- shared parts ----------

    private fun title(text: String): TextView = label(text, 22f, pal.ink, true)
    private fun section(text: String): TextView = label(text, 14f, pal.soft, true)
    private fun toast(text: String) { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
    private fun edit(t: Tx) { startActivity(Intent(this, AddActivity::class.java).putExtra("id", t.id)) }
    private fun listCard(): LinearLayout = card(pal).apply { setPadding(dp(14), dp(6), dp(14), dp(6)) }

    /** One movement: a tile in its group's colour, what it was over where and when, the amount at the end. check: a tick box before it. */
    private fun txRow(t: Tx, check: Boolean? = null, metaText: String? = null, onClick: () -> Unit): LinearLayout {
        val name = book.title(t)
        val tone = when { t.type == INC -> pal.plus; t.type == TRF -> pal.company; isDebt(t.type) -> pal.warn; else -> book.groupColorOf(t) }
        val markIcon = when { t.type == INC -> R.drawable.ic_down; t.type == TRF -> R.drawable.ic_swap; isDebt(t.type) -> R.drawable.ic_handshake; else -> 0 }
        val r = row().apply { setPadding(0, dp(9), 0, dp(9)); isClickable = true; setOnClickListener { onClick() } }
        if (check != null) r.addView(label(if (check) "✓" else "", 14f, pal.onAccent, true).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = if (check) shape(pal.company, dp(8).toFloat()) else shape(0, dp(8).toFloat(), pal.soft, dp(2))
            contentDescription = if (check) L("Ticked", "محدَّد") else L("Not ticked", "غير محدَّد")
        }, lp(dp(26), dp(26), r = dp(12)))
        val mark = name.take(1).uppercase(Locale.ROOT)
        if (markIcon != 0) r.addView(iconChip(pal, markIcon, tone, 42, 20), lp(dp(42), dp(42), r = dp(12)))
        else r.addView(label(mark, 17f, if (pal.night) pal.ink else tone, true).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = shape(alpha(tone, if (pal.night) 80 else 40), dp(14).toFloat())
        }, lp(dp(42), dp(42), r = dp(12)))
        val mid = column()
        mid.addView(label(name, 15f, pal.ink, true))
        val metaBase = metaText ?: when (t.type) {
            EXP -> book.groupNameOf(t) + " · " + book.accNameOf(t)
            INC -> book.accNameOf(t)
            BOR, LEN, PAY, GOT -> typeName(t.type) + " · " + book.accNameOf(t) + (if (t.reimbTs > 0 && (t.type == BOR || t.type == LEN)) " · " + L("due ", "يستحقّ ") + T.date(t.reimbTs) else "")
            else -> if (t.fee > 0) L("Fee ", "الرسوم ") + money(t.fee) else L("Between my accounts", "بين حساباتي")
        } + " · " + T.nice(t.ts, now) + (if (t.company) " · " + L("Company", "الشركة") else "") + (if (t.type != TRF && (t.party != 0L || t.xParty.isNotEmpty()) && t.note.isNotEmpty()) " · " + t.note else "")
        val clips = book.attCount[t.id] ?: 0
        val meta = if (clips > 0) "📎$clips · $metaBase" else metaBase
        mid.addView(label(meta, 12.5f, pal.soft), lp(WRAP, WRAP, t = dp(5)))
        r.addView(mid, lp(0, WRAP, 1f))
        val amount = when { t.type == INC -> "+ " + (if (t.owner != 0L) money(t.amount) else secret(t.amount)); t.type == TRF -> money(t.amount); isIn(t.type) -> "+ " + money(t.amount); else -> "− " + money(t.amount + t.fee) }
        r.addView(label(amount, 15f, when { t.type == INC -> pal.plus; t.type == TRF -> pal.soft; isDebt(t.type) -> pal.warn; t.company -> pal.company; else -> pal.ink }, true), lp(WRAP, WRAP, l = dp(10)))
        return r
    }

    private fun emptyCard(text: String): LinearLayout = card(pal).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(16), dp(28), dp(16), dp(28))
        addView(label(text, 15f, pal.soft, false, 4).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER })
    }

    private fun stat(name: String, value: String, color: Int = pal.ink): LinearLayout = card(pal).apply {
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(label(name, 12.5f, pal.soft))
        addView(label(value, 17f, color, true), lp(WRAP, WRAP, t = dp(6)))
    }

    private fun bars(values: LongArray, labels: Array<String>, highlight: Int, color: Int = pal.accent, future: Int = Int.MAX_VALUE, h: Int = 120): BarsView =
        BarsView(this, pal).apply { this.values = values; this.labels = labels; this.highlight = highlight; this.color = color; this.future = future; layoutParams = lp(MATCH, dp(h), t = dp(12)) }

    private fun askText(titleText: String, hintText: String, initial: String, number: Boolean, ok: (String) -> Unit) {
        val input = EditText(this).apply {
            inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            hint = hintText; setText(initial); setSelection(text.length)
        }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(input) }
        AlertDialog.Builder(this).setTitle(titleText).setView(box)
            .setPositiveButton(L("Save", "حفظ")) { _, _ -> ok(input.text.toString().trim()) }
            .setNegativeButton(L("Cancel", "إلغاء"), null).show()
    }

    private fun choose(titleText: String, names: List<String>, pick: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(titleText).setItems(names.toTypedArray()) { _, which -> pick(which) }.show()
    }

    // ---------- home ----------

    private fun home(col: LinearLayout) {
        val s = Summary(book, now)
        val budget = Prefs.budget(this)

        fun round(iconRes: Int, desc: String, click: () -> Unit): FrameLayout = FrameLayout(this).apply {
            background = shape(pal.card, dp(22).toFloat()); isClickable = true; contentDescription = desc; setOnClickListener { click() }
            addView(icon(iconRes, pal.ink, 20), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        val top = row()
        val names = column()
        names.addView(label(T.date(now) + " · by Aidibi", 12.5f, pal.soft))
        names.addView(label("Masarif", 22f, pal.ink, true), lp(WRAP, WRAP, t = dp(3)))
        top.addView(names, lp(0, WRAP, 1f))
        if (Prefs.lock(this)) top.addView(round(if (visible()) R.drawable.ic_unlock else R.drawable.ic_lock, if (visible()) L("Hide balances", "إخفاء الأرصدة") else L("Show balances", "إظهار الأرصدة")) {
            if (visible()) { Session.open = false; render() } else unlock()
        }, lp(dp(44), dp(44), r = dp(8)))
        top.addView(round(R.drawable.ic_gear, L("Settings", "الإعدادات")) { go(4) }, lp(dp(44), dp(44)))
        col.addView(top, lp(MATCH, WRAP, l = dp(4), r = dp(4), b = dp(14)))

        // the API key is about to stop working: say so before receipts stop being read
        val exp = Prefs.keyExpiry(this)
        if (exp != 0L && Prefs.apiKey(this).isNotEmpty() && exp - now < 7 * 86_400_000L) {
            val days = ((T.dayStart(exp) - T.dayStart(now)) / 86_400_000L).toInt()
            val text = if (days < 0) L("The Claude API key has expired. Make a new one in the Claude Console and paste it in Settings.", "انتهت صلاحية مفتاح Claude API. أنشئ مفتاحًا جديدًا في Claude Console والصقه في الإعدادات.")
            else if (days == 0) L("The Claude API key expires today. Make a new one in the Claude Console.", "تنتهي صلاحية مفتاح Claude API اليوم. أنشئ مفتاحًا جديدًا في Claude Console.")
            else L("The Claude API key expires in $days days. Make a new one in the Claude Console.", "تنتهي صلاحية مفتاح Claude API بعد $days يومًا. أنشئ مفتاحًا جديدًا في Claude Console.")
            val warn = card(pal, pal.companySoft).apply { isClickable = true; setOnClickListener { go(4) } }
            warn.addView(label("⚠ $text", 13.5f, pal.ink, true, 4))
            col.addView(warn, lp(MATCH, WRAP, b = dp(12)))
        }

        // a debt of mine that is due: said three days ahead, and until it is paid back
        val dueSoon = book.debts.filter { it.iOwe > 0 && it.dueOwe > 0 && T.dayStart(it.dueOwe) - T.dayStart(now) <= 3 * 86_400_000L }
        for (d in dueSoon) {
            val days = ((T.dayStart(d.dueOwe) - T.dayStart(now)) / 86_400_000L).toInt()
            val who = book.party(d.party)?.name ?: "?"
            val text = money(d.iOwe) + " $CUR " + L("to pay back to ", "للسداد إلى ") + who + " · " + (if (days < 0) L("late since ", "متأخّر منذ ") + T.date(d.dueOwe) else if (days == 0) L("today", "اليوم") else L("in $days days", "بعد $days يومًا"))
            val c = card(pal, pal.accentSoft).apply { isClickable = true; setOnClickListener { go(3) } }
            val r = row()
            r.addView(icon(R.drawable.ic_handshake, pal.warn, 20), lp(dp(20), dp(20), r = dp(10)))
            r.addView(label(text, 13.5f, pal.ink, true, 3), lp(0, WRAP, 1f))
            c.addView(r)
            col.addView(c, lp(MATCH, WRAP, b = dp(12)))
        }

        // the month at a glance: where the money went, and what is left of the budget
        val m0h = T.monthStart(s.ym); val m1h = T.monthStart(s.ym + 1)
        val byGroup = book.personal.filter { it.tx.ts in m0h until m1h }.groupBy { it.group }.map { (g, v) -> g to v.sumOf { it.amount } }.sortedByDescending { it.second }
        val shownG = byGroup.take(3)
        val restG = byGroup.drop(3).sumOf { it.second }
        val hero = card(pal).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
        val ring = row()
        ring.addView(DonutView(this, pal).apply {
            values = (shownG.map { it.second } + (if (restG > 0) listOf(restG) else emptyList())).toLongArray()
            colors = (shownG.map { book.groupColor(it.first) } + (if (restG > 0) listOf(pal.soft) else emptyList())).toIntArray()
            center = moneyShort(s.month); sub = CUR; centerSp = 19
            contentDescription = L("Spent in ", "مصروف ") + T.monthName(s.ym) + ": " + money(s.month) + " " + CUR
        }, lp(dp(118), dp(118)))
        val legend = column()
        legend.addView(label(L("Spent in ", "مصروفي في ") + T.monthName(s.ym), 12.5f, pal.soft))
        fun leg(color: Int, name: String, value: Long) {
            val r = row()
            r.addView(View(this).apply { background = shape(color, dp(3).toFloat()) }, lp(dp(10), dp(10), r = dp(8)))
            r.addView(label(name, 13f, pal.ink), lp(0, WRAP, 1f))
            r.addView(label(money(value), 13f, pal.ink, true), lp(WRAP, WRAP, l = dp(6)))
            legend.addView(r, lp(MATCH, WRAP, t = dp(8)))
        }
        if (byGroup.isEmpty()) legend.addView(label(L("Nothing spent yet this month.", "لا مصروف بعد هذا الشهر."), 13f, pal.ink, false, 2), lp(WRAP, WRAP, t = dp(8)))
        for ((g, v) in shownG) leg(book.groupColor(g), book.groupName(g), v)
        if (restG > 0) leg(pal.soft, L("Other groups", "تصنيفات أخرى"), restG)
        ring.addView(legend, lp(0, WRAP, 1f, l = dp(16)))
        hero.addView(ring)
        if (budget > 0) {
            val share = s.month.toFloat() / budget
            val tone = if (share >= 1f) pal.danger else if (share >= 0.8f) pal.warn else pal.accent
            hero.addView(meter(share, tone, pal.track, 8), lp(MATCH, WRAP, t = dp(14)))
            val bl = row()
            bl.addView(label(L("Budget ", "الميزانية ") + money(budget), 12.5f, pal.soft), lp(0, WRAP, 1f))
            bl.addView(label(if (s.month > budget) L("Over by ", "تجاوز بمقدار ") + money(s.month - budget) else money(budget - s.month) + L(" left", " متبقٍّ") + " · " + Math.round(share * 100) + "%", 12.5f, if (share >= 0.8f) tone else pal.ink, true))
            hero.addView(bl, lp(MATCH, WRAP, t = dp(8)))
        } else {
            hero.addView(label(L("Set a monthly budget ›", "حدِّد ميزانية شهرية ‹"), 13f, pal.accent, true).apply { setOnClickListener { askBudget() } }, lp(WRAP, WRAP, t = dp(12)))
        }
        col.addView(hero, lp(MATCH, WRAP))

        val stats = row()
        stats.addView(stat(L("Today", "اليوم"), money(s.today)), lp(0, WRAP, 1f))
        stats.addView(stat(L("This week", "هذا الأسبوع"), money(s.week)), lp(0, WRAP, 1f, l = dp(10)))
        stats.addView(stat(L("Per day", "المعدل اليومي"), money(s.perDay)), lp(0, WRAP, 1f, l = dp(10)))
        col.addView(stats, lp(MATCH, WRAP, t = dp(12)))

        // my accounts: one tile each, balances hidden until the fingerprint opens them
        val headA = row()
        headA.addView(section(L("My accounts", "حساباتي")), lp(0, WRAP, 1f))
        var sum = 0L
        val strip = row().apply { gravity = Gravity.TOP }
        for (a in book.accounts) {
            val bal = book.balance(a.id); sum += bal
            val t = column().apply {
                gravity = Gravity.CENTER_HORIZONTAL; background = shape(pal.card, dp(16).toFloat()); setPadding(dp(6), dp(10), dp(6), dp(10))
                isClickable = true; setOnClickListener { clearFilter(); fAcc = a.id; fPeriod = 5; go(1) }
            }
            t.addView(iconChip(pal, accIcon(a), a.color, 36, 18), lp(dp(36), dp(36)))
            t.addView(label(a.label, 12f, pal.ink, true).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER; gravity = Gravity.CENTER }, lp(MATCH, WRAP, t = dp(6)))
            t.addView(label(if (visible()) moneyShort(Math.abs(bal)).let { if (bal < 0) "−$it" else it } else "••••", 12f, if (visible() && bal < 0) pal.danger else pal.soft, visible()).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER; gravity = Gravity.CENTER }, lp(MATCH, WRAP, t = dp(4)))
            strip.addView(t, lp(dp(78), WRAP, r = dp(8)))
        }
        headA.addView(label(if (visible()) L("Total ", "المجموع ") + money(sum) else L("hidden", "مخفية"), 12.5f, if (visible()) pal.accent else pal.soft, visible()))
        col.addView(headA, lp(MATCH, WRAP, l = dp(4), r = dp(4), t = dp(18), b = dp(8)))
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }, lp(MATCH, WRAP))

        for (m in book.members) {
            val m0 = T.monthStart(s.ym); val m1 = T.monthStart(s.ym + 1)
            val theirs = book.shared.filter { it.owner == m.id && it.ts in m0 until m1 }
            val spent = theirs.sumOf { (if (it.type == EXP) it.amount else 0L) + (if (!isIn(it.type)) it.fee else 0L) }
            val gave = if (m.party == 0L) 0L else book.txs.filter { it.type == EXP && it.party == m.party && it.ts in m0 until m1 }.sumOf { it.amount }
            val c = card(pal).apply { isClickable = true; setOnClickListener { viewMember = m.id; clearFilter(); go(1) } }
            val mt = row()
            mt.addView(label(m.name, 15f, pal.ink, true), lp(0, WRAP, 1f))
            mt.addView(label(L("last file ", "آخر ملف ") + T.nice(m.updated, now) + "  " + L("›", "‹"), 12.5f, pal.soft))
            c.addView(mt)
            val two = row()
            two.addView(column().apply { addView(label(L("I gave this month", "أعطيتُه هذا الشهر"), 12.5f, pal.soft)); addView(label(money(gave), 17f, pal.ink, true), lp(WRAP, WRAP, t = dp(5))) }, lp(0, WRAP, 1f))
            two.addView(column().apply { addView(label(L("Spent this month", "صرف هذا الشهر"), 12.5f, pal.soft)); addView(label(money(spent), 17f, pal.accent, true), lp(WRAP, WRAP, t = dp(5))) }, lp(0, WRAP, 1f))
            c.addView(two, lp(MATCH, WRAP, t = dp(10)))
            col.addView(c, lp(MATCH, WRAP, t = dp(12)))
        }

        val day0 = T.dayStart(now)
        val days = (13 downTo 0).map { T.addDays(day0, -it) }
        val per = book.personal.filter { it.tx.ts >= days[0] }.groupBy { T.dayStart(it.tx.ts) }.mapValues { (_, v) -> v.sumOf { it.amount } }
        val chart = card(pal)
        chart.addView(section(L("Last 14 days", "آخر 14 يومًا")))
        chart.addView(bars(LongArray(14) { per[days[it]] ?: 0L }, Array(14) { T.dayOfMonth(days[it]).toString() }, 13))
        col.addView(chart, lp(MATCH, WRAP, t = dp(12)))

        col.addView(section(L("Latest", "آخر الحركات")), lp(WRAP, WRAP, l = dp(4), t = dp(22), b = dp(8)))
        if (book.txs.isEmpty()) {
            col.addView(emptyCard(L("Nothing yet.\nTap + and type the amount, then choose who it went to.", "لا توجد حركات بعد.\nاضغط + واكتب المبلغ ثم اختر الجهة.")), lp(MATCH, WRAP))
        } else {
            val list = listCard()
            book.txs.take(12).forEach { t -> list.addView(txRow(t) { edit(t) }) }
            col.addView(list, lp(MATCH, WRAP))
            if (book.txs.size > 12) col.addView(label(L("All movements ›", "كل الحركات ‹"), 13f, pal.accent, true).apply { setOnClickListener { clearFilter(); fPeriod = 5; go(1) } }, lp(WRAP, WRAP, l = dp(4), t = dp(12)))
        }
    }

    // ---------- movements, with the filter ----------

    private fun clearFilter() { fPeriod = 2; fType = -1; fAcc = 0L; fParty = 0L; fGroup = 0L; fKind = 0; fText = "" }

    private fun periodName(p: Int, ym: Int, from: Long, to: Long): String = when (p) {
        0 -> L("Today", "اليوم"); 1 -> L("This week", "هذا الأسبوع"); 2 -> L("This month", "هذا الشهر"); 3 -> L("Last month", "الشهر الماضي")
        4 -> L("This year", "هذه السنة"); 5 -> L("All time", "كل الفترة"); 7 -> T.date(from) + " – " + T.date(T.addDays(to, -1)); else -> T.monthYear(ym)
    }

    private fun periodRange(p: Int, ym: Int, from: Long, to: Long): LongRange {
        val today = T.dayStart(now); val tomorrow = T.addDays(today, 1); val cur = T.ym(now)
        return when (p) {
            0 -> today until tomorrow
            1 -> T.weekStart(now) until tomorrow
            2 -> T.monthStart(cur) until T.monthStart(cur + 1)
            3 -> T.monthStart(cur - 1) until T.monthStart(cur)
            4 -> T.monthStart(cur / 12 * 12) until T.monthStart(cur / 12 * 12 + 12)
            5 -> Long.MIN_VALUE until Long.MAX_VALUE
            7 -> from until to
            else -> T.monthStart(ym) until T.monthStart(ym + 1)
        }
    }

    private fun pickDay(titleText: String, done: (Long) -> Unit) {
        val c = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d -> done(T.dayStart(Calendar.getInstance().apply { set(y, m, d, 12, 0, 0) }.timeInMillis)) },
            c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply { setTitle(titleText); datePicker.maxDate = System.currentTimeMillis() }.show()
    }

    /** One of the ready periods, or any two dates. done gets the code and, for two dates, the first day and the day after the last. */
    private fun choosePeriod(done: (Int, Long, Long) -> Unit) {
        choose(L("Period", "الفترة"), listOf(L("Today", "اليوم"), L("This week", "هذا الأسبوع"), L("This month", "هذا الشهر"), L("Last month", "الشهر الماضي"), L("This year", "هذه السنة"), L("All time", "كل الفترة"),
            L("From a date to a date…", "من تاريخ إلى تاريخ…"))) { which ->
            if (which < 6) done(which, 0L, 0L)
            else pickDay(L("From", "من تاريخ")) { a -> pickDay(L("To", "إلى تاريخ")) { b -> done(7, Math.min(a, b), T.addDays(Math.max(a, b), 1)) } }
        }
    }

    private fun filtered(): List<Tx> {
        val range = periodRange(fPeriod, fYm, fFrom, fTo)
        val q = fText.trim().lowercase(Locale.ROOT)
        return book.txs.filter { t ->
            t.ts in range &&
                (fType < 0 || t.type == fType) &&
                (fAcc == 0L || t.acc == fAcc || t.toAcc == fAcc) &&
                (fParty == 0L || t.party == fParty) &&
                (fGroup == 0L || (t.type == EXP && t.group == fGroup) || (fGroup == book.feeGroup && t.fee > 0)) &&
                (fKind == 0 || (fKind == 1 && !t.company && t.type != TRF && !isDebt(t.type)) || (fKind == 2 && t.company)) &&
                (q.isEmpty() || book.title(t).lowercase(Locale.ROOT).contains(q) || t.note.lowercase(Locale.ROOT).contains(q))
        }
    }

    private fun movements(col: LinearLayout) {
        col.addView(title(L("Movements", "الحركات")))
        val member = book.members.firstOrNull { it.id == viewMember }
        if (member == null) viewMember = 0L
        if (book.members.isNotEmpty()) {
            val who = row()
            for ((id, name) in listOf(0L to L("Mine", "حركاتي")) + book.members.map { it.id to it.name }) {
                val on = id == viewMember
                who.addView(pill(name, if (on) pal.accent else pal.card, if (on) pal.onAccent else pal.ink, 14f).apply {
                    setPadding(dp(16), dp(10), dp(16), dp(10)); setOnClickListener { viewMember = id; render() }
                }, lp(WRAP, WRAP, r = dp(8)))
            }
            col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(who) }, lp(MATCH, WRAP, t = dp(12)))
        }
        if (member != null) { memberView(col, member); return }

        val search = EditText(this).apply {
            hint = L("Search a name or a note", "ابحث عن اسم أو ملاحظة")
            setText(fText); setSingleLine(true)
            setTextColor(pal.ink); setHintTextColor(alpha(pal.soft, 150)); textSize = 15f
            background = shape(pal.card, dp(16).toFloat())
            setPadding(dp(16), dp(12), dp(16), dp(12))
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { fText = s?.toString() ?: ""; fillMovements() }
            })
        }
        col.addView(search, lp(MATCH, WRAP, t = dp(12)))

        val chipsRow = row()
        fun chip(text: String, on: Boolean, click: () -> Unit) {
            chipsRow.addView(pill(text + "  ▾", if (on) pal.accent else pal.card, if (on) pal.onAccent else pal.ink, 13.5f).apply {
                setPadding(dp(14), dp(9), dp(14), dp(9)); setOnClickListener { click() }
            }, lp(WRAP, WRAP, r = dp(8)))
        }
        val allWord = L("All", "الكل")
        chip(periodName(fPeriod, fYm, fFrom, fTo), fPeriod != 5) { choosePeriod { p, a, b -> fPeriod = p; fFrom = a; fTo = b; render() } }
        val typeNames = (EXP..GOT).map { typeName(it) }
        chip(if (fType < 0) L("Type", "النوع") else typeNames[fType], fType >= 0) { choose(L("Type", "النوع"), listOf(allWord) + typeNames) { fType = it - 1; render() } }
        chip(if (fParty == 0L) L("Party", "الجهة") else book.party(fParty)?.name ?: "?", fParty != 0L) {
            val ps = book.partiesByUse
            choose(L("Party", "الجهة"), listOf(allWord) + ps.map { it.name }) { fParty = if (it == 0) 0L else ps[it - 1].id; render() }
        }
        chip(if (fAcc == 0L) L("Account", "الحساب") else book.accName(fAcc), fAcc != 0L) {
            choose(L("Account", "الحساب"), listOf(allWord) + book.accounts.map { it.label }) { fAcc = if (it == 0) 0L else book.accounts[it - 1].id; render() }
        }
        chip(if (fGroup == 0L) L("Group", "التصنيف") else book.groupName(fGroup), fGroup != 0L) {
            choose(L("Group", "التصنيف"), listOf(allWord) + book.groups.map { it.label }) { fGroup = if (it == 0) 0L else book.groups[it - 1].id; render() }
        }
        val kindNames = listOf(L("Personal", "شخصي"), L("Company", "الشركة"))
        chip(if (fKind == 0) L("Personal / Company", "شخصي / الشركة") else kindNames[fKind - 1], fKind != 0) { choose(L("Personal / Company", "شخصي / الشركة"), listOf(allWord) + kindNames) { fKind = it; render() } }
        if (fType >= 0 || fAcc != 0L || fParty != 0L || fGroup != 0L || fKind != 0 || fPeriod != 2 || fText.isNotEmpty()) {
            chipsRow.addView(pill("✕ " + L("Clear", "مسح"), 0, pal.danger, 13.5f, pal.danger).apply { setPadding(dp(14), dp(9), dp(14), dp(9)); setOnClickListener { clearFilter(); render() } })
        }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipsRow) }, lp(MATCH, WRAP, t = dp(10)))

        val box = column()
        txBox = box
        col.addView(box, lp(MATCH, WRAP))
        fillMovements()
    }

    /** What a family member recorded on their own phone, as of their last file: read only, apart from my own money. */
    private fun memberView(col: LinearLayout, m: Member) {
        val range = periodRange(fPeriod, fYm, fFrom, fTo)
        val list = book.shared.filter { it.owner == m.id && it.ts in range && (fType < 0 || it.type == fType) }
        val chipsRow = row()
        chipsRow.addView(pill(periodName(fPeriod, fYm, fFrom, fTo) + "  ▾", pal.accent, pal.onAccent, 13.5f).apply {
            setPadding(dp(14), dp(9), dp(14), dp(9)); setOnClickListener { choosePeriod { p, a, b -> fPeriod = p; fFrom = a; fTo = b; render() } }
        }, lp(WRAP, WRAP, r = dp(8)))
        val typeNames = (EXP..GOT).map { typeName(it) }
        chipsRow.addView(pill((if (fType < 0) L("Type", "النوع") else typeNames[fType]) + "  ▾", if (fType >= 0) pal.accent else pal.card, if (fType >= 0) pal.onAccent else pal.ink, 13.5f).apply {
            setPadding(dp(14), dp(9), dp(14), dp(9)); setOnClickListener { choose(L("Type", "النوع"), listOf(L("All", "الكل")) + typeNames) { fType = it - 1; render() } }
        }, lp(WRAP, WRAP))
        col.addView(chipsRow, lp(MATCH, WRAP, t = dp(10)))
        col.addView(label(L("As of the file of ", "بحسب ملف ") + T.full(m.updated), 12.5f, pal.soft), lp(WRAP, WRAP, l = dp(4), t = dp(8)))

        val spent = list.sumOf { (if (it.type == EXP) it.amount else 0L) + (if (!isIn(it.type)) it.fee else 0L) }
        val received = list.filter { it.type == INC }.sumOf { it.amount }
        val gave = if (m.party == 0L) 0L else book.txs.filter { it.type == EXP && it.party == m.party && it.ts in range }.sumOf { it.amount }
        val sum = row()
        sum.addView(stat(L("I gave", "أعطيتُه"), money(gave)), lp(0, WRAP, 1f))
        sum.addView(stat(L("Received (his record)", "استلم (بتسجيله)"), money(received), pal.plus), lp(0, WRAP, 1f, l = dp(10)))
        sum.addView(stat(L("Spent", "صرف"), money(spent), pal.accent), lp(0, WRAP, 1f, l = dp(10)))
        col.addView(sum, lp(MATCH, WRAP, t = dp(10)))
        if (m.party != 0L && gave != received) col.addView(label(L("What I gave and what was recorded as received differ by ", "الفرق بين ما أعطيتُه وما سُجِّل مستلَمًا: ") + money(Math.abs(gave - received)), 12.5f, pal.warn, false, 2), lp(WRAP, WRAP, l = dp(4), t = dp(8)))

        if (list.isEmpty()) { col.addView(emptyCard(L("Nothing in this period.", "لا توجد حركات في هذه الفترة.")), lp(MATCH, WRAP, t = dp(12))); return }
        val byGroup = list.filter { it.type == EXP }.groupBy { it.xGroup }.map { (g, v) -> Triple(g.ifEmpty { L("Other", "أخرى") }, v.sumOf { it.amount }, v[0].xColor) }.sortedByDescending { it.second }
        if (byGroup.isNotEmpty()) {
            val groups = card(pal)
            groups.addView(section(L("Where it went", "أين صُرف")))
            for ((g, v, color) in byGroup) {
                val r = row()
                r.addView(label(g, 15f, pal.ink, true), lp(0, WRAP, 1f))
                r.addView(label(money(v), 15f, pal.ink, true))
                groups.addView(r, lp(MATCH, WRAP, t = dp(14)))
                groups.addView(meter(v.toFloat() / byGroup[0].second, if (color != 0) color else pal.soft, pal.track), lp(MATCH, WRAP, t = dp(7)))
            }
            col.addView(groups, lp(MATCH, WRAP, t = dp(12)))
        }
        val rows = listCard()
        list.take(300).forEach { t -> rows.addView(txRow(t) { detail(t) }) }
        col.addView(rows, lp(MATCH, WRAP, t = dp(12)))
    }

    /** The sums and the rows under the filter. Called alone while the person types in the search box, so the box keeps its focus. */
    private fun fillMovements() {
        val box = txBox ?: return
        box.removeAllViews()
        val list = filtered()
        val spent = list.sumOf { (if (it.type == EXP) it.amount else 0L) + (if (!isIn(it.type)) it.fee else 0L) }
        val received = list.filter { it.type == INC }.sumOf { it.amount }
        val sum = row()
        sum.addView(stat(L("Paid", "المدفوع"), money(spent)), lp(0, WRAP, 1f))
        sum.addView(stat(L("Received", "الوارد"), secret(received), pal.plus), lp(0, WRAP, 1f, l = dp(10)))
        sum.addView(stat(L("Movements", "الحركات"), list.size.toString()), lp(0, WRAP, 1f, l = dp(10)))
        box.addView(sum, lp(MATCH, WRAP, t = dp(12)))
        if (list.isEmpty()) { box.addView(emptyCard(L("No movement matches this filter.", "لا توجد حركات تطابق هذا الفلتر.")), lp(MATCH, WRAP, t = dp(12))); return }
        val rows = listCard()
        list.take(300).forEach { t -> rows.addView(txRow(t) { edit(t) }) }
        box.addView(rows, lp(MATCH, WRAP, t = dp(12)))
        if (list.size > 300) box.addView(label(L("Showing the latest 300. Narrow the filter to see the rest.", "تُعرض آخر 300 حركة. ضيِّق الفلتر لرؤية البقية."), 12.5f, pal.soft, false, 2), lp(WRAP, WRAP, l = dp(4), t = dp(8)))
    }

    // ---------- stats ----------

    private fun stats(col: LinearLayout) {
        val nowYm = T.ym(now)
        val monthMode = sPeriod == 6
        col.addView(title(L("Stats", "الإحصاءات")))
        val head = row()
        fun arrow(text: String, step: Int, on: Boolean) = label(text, 24f, if (on) pal.accent else pal.track, true).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = shape(pal.card, dp(14).toFloat())
            if (on) setOnClickListener { statsYm += step; render() }
        }
        if (monthMode) head.addView(arrow(L("‹", "›"), -1, true), lp(dp(44), dp(44), r = dp(8)))
        head.addView(pill(periodName(sPeriod, statsYm, sFrom, sTo) + "  ▾", pal.card, pal.ink, 16f).apply {
            setOnClickListener {
                choosePeriod { p, a, b ->
                    when (p) { 2 -> { sPeriod = 6; statsYm = nowYm }; 3 -> { sPeriod = 6; statsYm = nowYm - 1 }; else -> { sPeriod = p; sFrom = a; sTo = b } }
                    render()
                }
            }
        }, lp(0, WRAP, 1f))
        if (monthMode) head.addView(arrow(L("›", "‹"), 1, statsYm < nowYm), lp(dp(44), dp(44), l = dp(8)))
        col.addView(head, lp(MATCH, WRAP, t = dp(12)))

        val seg = row().apply { background = shape(pal.card, dp(100).toFloat()); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        listOf(L("All", "الكل"), L("Personal", "شخصي"), L("Company", "الشركة")).forEachIndexed { i, name ->
            val on = statsKind == i
            seg.addView(pill(name, if (on) (if (i == 2) pal.company else pal.accent) else 0, if (on) pal.onAccent else pal.soft, 14f).apply {
                setPadding(dp(8), dp(9), dp(8), dp(9)); setOnClickListener { statsKind = i; render() }
            }, lp(0, WRAP, 1f))
        }
        col.addView(seg, lp(MATCH, WRAP, t = dp(12)))

        val pool = book.spends.filter { statsKind == 0 || (statsKind == 1 && !it.tx.company) || (statsKind == 2 && it.tx.company) }
        val range = periodRange(sPeriod, statsYm, sFrom, sTo)
        val list = pool.filter { it.tx.ts in range }
        val total = list.sumOf { it.amount }
        val tone = if (statsKind == 2) pal.company else pal.accent
        // the days that the period really covers, up to today
        val start = T.dayStart(if (range.first == Long.MIN_VALUE) (list.minOfOrNull { it.tx.ts } ?: now) else range.first)
        val end = T.dayStart(Math.max(start, Math.min(range.last, now)))
        val days = (((end - start + 43_200_000L) / 86_400_000L).toInt() + 1).coerceAtLeast(1)
        fun openList(set: () -> Unit) { clearFilter(); fPeriod = sPeriod; fYm = statsYm; fFrom = sFrom; fTo = sTo; fKind = statsKind; set(); go(1) }

        val sum = card(pal)
        sum.addView(label(L("Spent", "المصروف"), 13f, pal.soft))
        val line = row().apply { gravity = Gravity.BOTTOM }
        line.addView(label(money(total), 32f, tone, true))
        line.addView(label(CUR, 14f, pal.soft), lp(WRAP, WRAP, l = dp(8), b = dp(5)))
        sum.addView(line, lp(WRAP, WRAP, t = dp(6)))
        val prev = if (monthMode) pool.filter { it.tx.ts >= T.monthStart(statsYm - 1) && it.tx.ts < T.monthStart(statsYm) }.sumOf { it.amount } else 0L
        val vs = if (prev > 0 && total > 0) {
            val pct = Math.round((total - prev) * 100.0 / prev)
            " · " + (if (pct >= 0) "▲ " else "▼ ") + Math.abs(pct) + "% " + L("vs ", "عن ") + T.monthShort(statsYm - 1)
        } else ""
        sum.addView(label(money(total / days) + L(" a day over ", " يوميًّا على مدى ") + days + L(" days", " يومًا") + vs, 13f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(8)))
        val income = book.txs.filter { it.type == INC && it.ts in range }.sumOf { it.amount }
        if (statsKind != 2 && income > 0) sum.addView(label(L("Income of the period: ", "وارد الفترة: ") + secret(income), 13f, pal.plus, true), lp(WRAP, WRAP, t = dp(6)))
        col.addView(sum, lp(MATCH, WRAP, t = dp(12)))

        if (list.isEmpty()) {
            col.addView(emptyCard(L("Nothing recorded in this period.", "لا شيء مسجَّل في هذه الفترة.")), lp(MATCH, WRAP, t = dp(12)))
        } else {
            val byGroup = list.groupBy { it.group }.map { (g, v) -> g to v.sumOf { it.amount } }.sortedByDescending { it.second }

            // the chart: three ways to look at the same period
            val byDay = days <= 45
            val values: LongArray; val labels: Array<String>
            if (byDay) {
                val index = HashMap<Long, Int>()
                val ds = (0 until days).map { T.addDays(start, it) }
                ds.forEachIndexed { i, d -> index[d] = i }
                values = LongArray(days)
                list.forEach { sp -> index[T.dayStart(sp.tx.ts)]?.let { values[it] += sp.amount } }
                labels = Array(days) { T.dayOfMonth(ds[it]).toString() }
            } else {
                val last = T.ym(end); val n = (last - T.ym(start) + 1).coerceIn(1, 36); val base = last - n + 1
                values = LongArray(n)
                list.forEach { sp -> val i = T.ym(sp.tx.ts) - base; if (i in 0 until n) values[i] += sp.amount }
                labels = Array(n) { ((base + it) % 12 + 1).toString() + "/" + ((base + it) / 12 % 100) }
            }
            val chart = card(pal)
            val kinds = row().apply { background = shape(pal.bg, dp(100).toFloat()); setPadding(dp(4), dp(4), dp(4), dp(4)) }
            listOf(L("Bars", "أعمدة"), L("Running total", "خط تراكمي"), L("Shares", "دائرة")).forEachIndexed { i, name ->
                val on = chartKind == i
                kinds.addView(pill(name, if (on) tone else 0, if (on) inkOn(tone) else pal.soft, 13.5f).apply {
                    setPadding(dp(6), dp(8), dp(6), dp(8)); setOnClickListener { chartKind = i; render() }
                }, lp(0, WRAP, 1f))
            }
            chart.addView(kinds, lp(MATCH, WRAP))
            val top = values.indices.maxByOrNull { values[it] } ?: 0
            val unit = if (byDay) L("day by day", "يومًا بيوم") else L("month by month", "شهرًا بشهر")
            when (chartKind) {
                0 -> {
                    chart.addView(label(L("Spending, ", "المصروف ") + unit + " · " + L("highest: ", "الأعلى: ") + labels[top] + " (" + money(values[top]) + ")", 13f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(12)))
                    chart.addView(bars(values, labels, if (byDay && end == T.dayStart(now)) values.size - 1 else top, tone, h = 140))
                }
                1 -> {
                    var run = 0L
                    val cum = LongArray(values.size) { run += values[it]; run }
                    chart.addView(label(L("How the total built up, ", "كيف تراكم المجموع ") + unit, 13f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(12)))
                    chart.addView(LineView(this, pal).apply { this.values = cum; this.labels = labels; color = tone }, lp(MATCH, dp(150), t = dp(8)))
                }
                else -> {
                    chart.addView(label(L("Share of each group", "حصة كل تصنيف"), 13f, pal.soft), lp(WRAP, WRAP, t = dp(12)))
                    chart.addView(DonutView(this, pal).apply {
                        this.values = LongArray(byGroup.size) { byGroup[it].second }
                        colors = IntArray(byGroup.size) { book.groupColor(byGroup[it].first) }
                        center = moneyShort(total); sub = CUR
                    }, lp(MATCH, dp(190), t = dp(10)))
                }
            }
            col.addView(chart, lp(MATCH, WRAP, t = dp(12)))

            val groups = card(pal)
            groups.addView(section(L("By group", "حسب التصنيف")))
            for ((g, v) in byGroup) {
                val r = row().apply { isClickable = true; setOnClickListener { openList { fGroup = g } } }
                r.addView(View(this).apply { background = shape(book.groupColor(g), dp(6).toFloat()) }, lp(dp(12), dp(12), r = dp(10)))
                r.addView(label(book.groupName(g), 15f, pal.ink, true), lp(0, WRAP, 1f))
                r.addView(label(money(v), 15f, pal.ink, true))
                r.addView(label(Math.round(v * 100.0 / total).toString() + "%", 13f, pal.soft).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_END }, lp(dp(42), WRAP))
                groups.addView(r, lp(MATCH, WRAP, t = dp(14)))
                groups.addView(meter(v.toFloat() / byGroup[0].second, book.groupColor(g), pal.track), lp(MATCH, WRAP, t = dp(7)))
            }
            col.addView(groups, lp(MATCH, WRAP, t = dp(12)))

            val byParty = list.filter { !it.isFee && it.tx.party != 0L }.groupBy { it.tx.party }.map { (p, v) -> p to v.sumOf { it.amount } }.sortedByDescending { it.second }.take(12)
            if (byParty.isNotEmpty()) {
                val parties = card(pal)
                parties.addView(section(L("By party", "حسب الجهة")))
                for ((p, v) in byParty) {
                    val party = book.party(p) ?: continue
                    val r = row().apply { isClickable = true; setOnClickListener { openList { fParty = p } } }
                    r.addView(label(party.name, 15f, pal.ink, true), lp(0, WRAP, 1f))
                    r.addView(label(money(v), 15f, pal.ink, true))
                    r.addView(label(Math.round(v * 100.0 / total).toString() + "%", 13f, pal.soft).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_END }, lp(dp(42), WRAP))
                    parties.addView(r, lp(MATCH, WRAP, t = dp(14)))
                    parties.addView(meter(v.toFloat() / byParty[0].second, book.groupColor(party.group), pal.track), lp(MATCH, WRAP, t = dp(7)))
                }
                col.addView(parties, lp(MATCH, WRAP, t = dp(12)))
            }
        }

        if (monthMode) {
            val six = (5 downTo 0).map { statsYm - it }
            val months = card(pal)
            months.addView(section(L("Last 6 months", "آخر 6 أشهر")))
            val mv = LongArray(6) { i -> pool.filter { it.tx.ts >= T.monthStart(six[i]) && it.tx.ts < T.monthStart(six[i] + 1) }.sumOf { it.amount } }
            months.addView(bars(mv, Array(6) { if (Lang.ar) (six[it] % 12 + 1).toString() + "/" + (six[it] / 12 % 100) else T.monthShort(six[it]) }, 5, tone, h = 110))
            val nz = mv.filter { it > 0 }
            if (nz.size > 1) months.addView(label(L("Monthly average: ", "المعدل الشهري: ") + money(nz.sum() / nz.size), 13f, pal.soft), lp(WRAP, WRAP, t = dp(8)))
            col.addView(months, lp(MATCH, WRAP, t = dp(12)))
        }

        col.addView(pill(L("See the movements of this period", "عرض حركات هذه الفترة"), pal.accentSoft, pal.accent, 14f).apply { setOnClickListener { openList { } } }, lp(MATCH, WRAP, t = dp(14)))
    }

    // ---------- company ----------

    /** Debts with people, then the company's: everything that is owed, either way, on one page. */
    private fun debts(col: LinearLayout) {
        col.addView(title(L("Debts", "الديون")))
        col.addView(label(L("What people and the company owe me, and what I owe.", "ما لي عند الناس والشركة، وما عليّ."), 13.5f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(6)))
        val s = Summary(book, now)
        fun tile(iconRes: Int, tone: Int, name: String, value: Long): LinearLayout = card(pal).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            val r = row()
            r.addView(iconChip(pal, iconRes, tone, 36, 18), lp(dp(36), dp(36), r = dp(10)))
            val c = column()
            c.addView(label(name, 12.5f, pal.soft))
            c.addView(label(money(value), 18f, tone, true), lp(WRAP, WRAP, t = dp(4)))
            r.addView(c, lp(0, WRAP, 1f))
            addView(r)
        }
        val two = row()
        two.addView(tile(R.drawable.ic_down, pal.plus, L("Owed to me", "لي"), book.owedToMe + s.owed), lp(0, WRAP, 1f))
        two.addView(tile(R.drawable.ic_up, pal.warn, L("I owe", "عليّ"), book.iOwe), lp(0, WRAP, 1f, l = dp(10)))
        col.addView(two, lp(MATCH, WRAP, t = dp(14)))

        val newRow = row()
        fun start(text: String, type: Int) {
            newRow.addView(pill(text, pal.accentSoft, pal.accent, 13.5f).apply {
                setPadding(dp(10), dp(11), dp(10), dp(11)); setOnClickListener { startActivity(Intent(this@MainActivity, AddActivity::class.java).putExtra("type", type)) }
            }, lp(0, WRAP, 1f, r = if (newRow.childCount == 0) dp(8) else 0))
        }
        start(L("+ I borrowed", "+ اقترضتُ"), BOR); start(L("+ I lent", "+ أقرضتُ"), LEN)
        col.addView(newRow, lp(MATCH, WRAP, t = dp(12)))

        fun list(titleText: String, items: List<Debt>, mine: Boolean) {
            col.addView(section(titleText), lp(WRAP, WRAP, l = dp(4), t = dp(22), b = dp(8)))
            if (items.isEmpty()) { col.addView(emptyCard(if (mine) L("You owe nothing.", "لا شيء عليك.") else L("Nobody owes you.", "لا شيء لك عند أحد.")), lp(MATCH, WRAP)); return }
            val box = listCard()
            for (d in items) {
                val p = book.party(d.party); val amount = if (mine) d.iOwe else d.owesMe; val due = if (mine) d.dueOwe else d.dueOwed
                val late = due > 0 && T.dayStart(due) < T.dayStart(now)
                val r = row().apply { setPadding(0, dp(9), 0, dp(9)); isClickable = true }
                r.addView(iconChip(pal, R.drawable.ic_person, if (mine) pal.warn else pal.plus, 42, 20), lp(dp(42), dp(42), r = dp(12)))
                val mid = column()
                mid.addView(label(p?.name ?: "?", 15f, pal.ink, true))
                mid.addView(label(if (due > 0) (if (late) L("late since ", "متأخّر منذ ") else L("due ", "يستحقّ ")) + T.date(due) else L("no date set", "بلا تاريخ"), 12.5f, if (late) pal.danger else pal.soft, late), lp(WRAP, WRAP, t = dp(5)))
                r.addView(mid, lp(0, WRAP, 1f))
                r.addView(label(money(amount), 15f, if (mine) pal.warn else pal.plus, true), lp(WRAP, WRAP, l = dp(10)))
                r.setOnClickListener {
                    choose(p?.name ?: "?", listOf(if (mine) L("I paid back…", "سدّدتُ…") else L("Got back…", "استرددتُ…"), L("See the movements", "عرض الحركات"))) { which ->
                        if (which == 0) startActivity(Intent(this, AddActivity::class.java).putExtra("type", if (mine) PAY else GOT).putExtra("party", d.party).putExtra("amount", amount))
                        else { clearFilter(); fParty = d.party; fPeriod = 5; go(1) }
                    }
                }
                box.addView(r)
            }
            col.addView(box, lp(MATCH, WRAP))
        }
        list(L("I owe", "عليّ"), book.debts.filter { it.iOwe > 0 }, true)
        list(L("Owed to me by people", "لي عند الناس"), book.debts.filter { it.owesMe > 0 }, false)
        company(col)
    }

    private fun company(col: LinearLayout) {
        val s = Summary(book, now)
        col.addView(label(L("The company", "الشركة"), 18f, pal.ink, true), lp(WRAP, WRAP, l = dp(4), t = dp(30)))
        col.addView(label(L("What I paid for the company and get back later.", "ما دفعتُه عن الشركة وأستردّه لاحقًا."), 13.5f, pal.soft, false, 2), lp(WRAP, WRAP, l = dp(4), t = dp(6)))

        val hero = card(pal, pal.companySoft).apply { setPadding(dp(20), dp(18), dp(20), dp(18)) }
        hero.addView(label(L("Still to get back", "المتبقي للاسترداد"), 14f, pal.company, true))
        val line = row().apply { gravity = Gravity.BOTTOM }
        line.addView(label(money(s.owed), 36f, pal.company, true))
        line.addView(label(CUR, 14f, pal.soft), lp(WRAP, WRAP, l = dp(8), b = dp(6)))
        hero.addView(line, lp(WRAP, WRAP, t = dp(8)))
        hero.addView(label(s.owedList.size.toString() + L(" payments waiting", " دفعة بانتظار الاسترداد") + " · " + L("this month: ", "هذا الشهر: ") + money(s.companyMonth), 13f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(8)))
        col.addView(hero, lp(MATCH, WRAP, t = dp(14)))

        val anyCompany = book.txs.any { it.type == EXP && it.company }
        if (s.owedList.isEmpty()) {
            col.addView(emptyCard(if (anyCompany) L("Everything is paid back.", "تم استرداد كل شيء.") else L("Nothing yet.\nWhen you add an expense, choose \"For the company\".", "لا شيء بعد.\nعند إضافة مصروف اختر «عن الشركة».")), lp(MATCH, WRAP, t = dp(12)))
        } else {
            val picked = s.owedList.filter { it.id in sel }
            val pickedSum = picked.sumOf { it.amount + it.fee }
            val allOn = picked.size == s.owedList.size
            val bar = row()
            bar.addView(pill(if (allOn) L("Untick all", "إلغاء تحديد الكل") else L("Tick all", "تحديد الكل"), 0, pal.company, 14f, pal.company).apply {
                setOnClickListener { if (allOn) sel.clear() else sel.addAll(s.owedList.map { it.id }); render() }
            }, lp(WRAP, WRAP))
            bar.addView(pill(if (picked.isEmpty()) L("Tick what you got back", "حدِّد ما استرددتَه") else L("Got back ", "استرددتُ ") + money(pickedSum), if (picked.isEmpty()) pal.track else pal.company, if (picked.isEmpty()) pal.soft else 0xFFFFFFFF.toInt(), 14f).apply {
                if (picked.isNotEmpty()) setOnClickListener {
                    // The money comes back onto one of my accounts: it is written there as an income.
                    choose(L("Received on which account?", "على أيّ حساب استلمتَ المبلغ؟"), book.accounts.map { it.label }) { which ->
                        db.reimburse(picked, book.accounts[which].id, System.currentTimeMillis(), L("Paid back by the company", "استرداد من الشركة"))
                        sel.clear(); reload()
                    }
                }
            }, lp(0, WRAP, 1f, l = dp(10)))
            col.addView(bar, lp(MATCH, WRAP, t = dp(14)))

            val rows = listCard()
            s.owedList.forEach { t ->
                rows.addView(txRow(t, t.id in sel, book.groupName(t.group) + " · " + book.accName(t.acc) + " · " + T.nice(t.ts, now)) { if (!sel.add(t.id)) sel.remove(t.id); render() }.apply {
                    setOnLongClickListener { edit(t); true }
                })
            }
            col.addView(rows, lp(MATCH, WRAP, t = dp(12)))
            col.addView(label(L("Tap to tick · hold to edit", "اضغط للتحديد · اضغط مطوَّلًا للتعديل"), 12.5f, pal.soft), lp(WRAP, WRAP, l = dp(4), t = dp(8)))
        }

        val done = book.txs.filter { it.type == EXP && it.company && it.reimbursed }.sortedByDescending { it.reimbTs }
        if (done.isNotEmpty()) {
            col.addView(section(L("Paid back", "تم استردادها") + " · " + money(done.sumOf { it.amount + it.fee })), lp(WRAP, WRAP, l = dp(4), t = dp(22), b = dp(8)))
            val rows = listCard()
            done.take(40).forEach { t ->
                rows.addView(txRow(t, null, L("Paid ", "دُفعت ") + T.date(t.ts) + " · " + L("got back ", "استُردّت ") + T.date(t.reimbTs)) {
                    choose(book.title(t) + " · " + money(t.amount + t.fee), listOf(L("Not paid back after all", "إلغاء الاسترداد"), L("Edit", "تعديل"))) { which ->
                        if (which == 0) { db.unReimburse(t); reload() } else edit(t)
                    }
                })
            }
            col.addView(rows, lp(MATCH, WRAP))
        }
    }

    // ---------- settings ----------

    private fun manageRow(box: LinearLayout, color: Int, name: String, value: String, click: () -> Unit) {
        val r = row().apply { setPadding(0, dp(11), 0, dp(11)); isClickable = true; setOnClickListener { click() } }
        r.addView(View(this).apply { background = shape(color, dp(6).toFloat()) }, lp(dp(12), dp(12), r = dp(10)))
        r.addView(label(name, 15f, pal.ink, true), lp(0, WRAP, 1f))
        r.addView(label(value, 13f, pal.soft), lp(WRAP, WRAP, l = dp(8)))
        box.addView(r)
    }

    private fun addButton(box: LinearLayout, text: String, click: () -> Unit) {
        box.addView(pill("+ $text", pal.accentSoft, pal.accent, 14f).apply { setPadding(dp(16), dp(9), dp(16), dp(9)); setOnClickListener { click() } }, lp(WRAP, WRAP, t = dp(8)))
    }

    private fun settings(col: LinearLayout) {
        col.addView(title(L("Settings", "الإعدادات")))

        val lang = card(pal)
        lang.addView(section(L("Language", "اللغة")))
        val lr = row()
        listOf("English" to false, "العربية" to true).forEachIndexed { i, (name, ar) ->
            val on = Lang.ar == ar
            lr.addView(pill(name, if (on) pal.accent else 0, if (on) pal.onAccent else pal.ink, 15f, if (on) 0 else pal.track).apply {
                setOnClickListener { if (!on) { Prefs.setLang(this@MainActivity, ar); Widget.refresh(this@MainActivity); recreate() } }
            }, lp(0, WRAP, 1f, l = if (i == 0) 0 else dp(10)))
        }
        lang.addView(lr, lp(MATCH, WRAP, t = dp(12)))
        col.addView(lang, lp(MATCH, WRAP, t = dp(16)))

        val look = card(pal)
        look.addView(section(L("Colour of the app", "لون التطبيق") + " · " + Themes.name(Prefs.theme(this))))
        val dots = row()
        for (i in Themes.all.indices) {
            val on = Prefs.theme(this) == i
            val c = Themes.all[i][if (pal.night) 1 else 0].toInt()
            dots.addView(label(if (on) "✓" else "", 16f, inkOn(c), true).apply {
                gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                background = shape(c, dp(22).toFloat(), pal.ink, if (on) dp(2) else 0)
                contentDescription = Themes.name(i)
                isClickable = true
                setOnClickListener { Prefs.setTheme(this@MainActivity, i); Widget.refresh(this@MainActivity); recreate() }
            }, lp(dp(44), dp(44), r = dp(10)))
        }
        look.addView(dots, lp(WRAP, WRAP, t = dp(12)))
        val darkNames = listOf(L("As the phone", "حسب الهاتف"), L("Light", "فاتح"), L("Dark", "داكن"))
        manageRow(look, pal.track, L("Light or dark", "فاتح أو داكن"), darkNames[Prefs.dark(this)]) {
            choose(L("Light or dark", "فاتح أو داكن"), darkNames) { which -> Prefs.setDark(this, which); recreate() }
        }
        col.addView(look, lp(MATCH, WRAP, t = dp(12)))

        val budget = Prefs.budget(this)
        val b = card(pal)
        b.addView(section(L("Monthly budget (personal)", "الميزانية الشهرية (الشخصية)")))
        b.addView(label(if (budget > 0) money(budget) + " " + CUR else L("Not set", "غير محدَّدة"), 22f, pal.ink, true), lp(WRAP, WRAP, t = dp(10)))
        b.addView(label(L("A warning shows at 80% and when you pass it.", "يظهر تنبيه عند بلوغ 80% وعند تجاوزها."), 13f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(6)))
        b.addView(pill(L("Change", "تغيير"), pal.accentSoft, pal.accent, 14f).apply { setOnClickListener { askBudget() } }, lp(WRAP, WRAP, t = dp(12)))
        col.addView(b, lp(MATCH, WRAP, t = dp(12)))

        val lock = card(pal)
        lock.addView(section(L("Privacy", "الخصوصية")))
        val lockOn = Prefs.lock(this)
        lock.addView(label(if (lockOn) L("Balances and income are hidden until the fingerprint opens them.", "الأرصدة والوارد مخفيّة إلى أن تُفتح بالبصمة.") else L("Balances and income always show.", "الأرصدة والوارد ظاهرة دائمًا."), 14f, pal.ink, false, 3), lp(WRAP, WRAP, t = dp(8)))
        lock.addView(pill(if (lockOn) L("Turn the lock off", "إيقاف القفل") else L("Turn the lock on", "تفعيل القفل"), pal.accentSoft, pal.accent, 14f).apply {
            setOnClickListener { if (lockOn) unlock { Prefs.setLock(this@MainActivity, false); render() } else { Prefs.setLock(this@MainActivity, true); Session.open = false; render() } }
        }, lp(WRAP, WRAP, t = dp(12)))
        col.addView(lock, lp(MATCH, WRAP, t = dp(12)))

        // reading receipts
        val read = card(pal)
        read.addView(section(L("Reading receipts", "قراءة الوصولات")))
        read.addView(label(L("In Wave, Max it or the bank's app, tap Share on a receipt and choose Masarif. An Orange SMS: hold it, Share, Masarif.", "في Wave أو Max it أو تطبيق البنك اضغط «مشاركة» على الوصل واختر Masarif. ولرسالة Orange: اضغط عليها مطوَّلًا ثم «مشاركة» ثم Masarif."), 13f, pal.soft, false, 5), lp(WRAP, WRAP, t = dp(6)))
        val key = Prefs.apiKey(this)
        manageRow(read, if (key.isEmpty()) pal.track else pal.plus, L("Claude API key", "مفتاح Claude API"), if (key.isEmpty()) L("not set", "غير مضبوط") else "••••" + key.takeLast(4)) {
            askText(L("Claude API key", "مفتاح Claude API"), L("Paste the key from the Claude Console. Empty to remove it.", "الصق المفتاح من Claude Console. اتركه فارغًا لإزالته."), "", false) { v -> Prefs.setApiKey(this, v.trim()); if (v.trim().isEmpty()) Prefs.setKeyExpiry(this, 0L); render() }
        }
        if (key.isNotEmpty()) {
            val exp = Prefs.keyExpiry(this)
            manageRow(read, if (exp != 0L && exp - now < 7 * 86_400_000L) pal.warn else pal.track, L("Key expires on", "تاريخ انتهاء المفتاح"), if (exp == 0L) L("not set", "غير مضبوط") else T.date(exp) + " " + Calendar.getInstance().apply { timeInMillis = exp }.get(Calendar.YEAR)) {
                val c = Calendar.getInstance().apply { if (exp != 0L) timeInMillis = exp }
                DatePickerDialog(this, { _, y, m, d -> Prefs.setKeyExpiry(this, Calendar.getInstance().apply { set(y, m, d, 12, 0, 0) }.timeInMillis); render() },
                    c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
                    setTitle(L("The expiry date shown in the Claude Console", "تاريخ الانتهاء الظاهر في Claude Console"))
                    setButton(android.content.DialogInterface.BUTTON_NEUTRAL, L("None", "بلا تاريخ")) { _, _ -> Prefs.setKeyExpiry(this@MainActivity, 0L); render() }
                }.show()
            }
        }
        manageRow(read, pal.track, L("My name on receipts", "اسمي في الوصولات"), Prefs.myName(this).ifEmpty { "—" }) {
            askText(L("My name on receipts", "اسمي في الوصولات"), L("As the bank and the wallets print it", "كما يطبعه البنك والمحافظ"), Prefs.myName(this), false) { v -> Prefs.setMyName(this, v.trim().replace(Regex("\\s+"), " ").take(60)); render() }
        }
        manageRow(read, pal.track, L("My own numbers", "أرقامي أنا"), Prefs.myNumbers(this).ifEmpty { "—" }) {
            askText(L("My own numbers", "أرقامي أنا"), L("So a receipt knows which side is you", "ليُعرف في الوصل أيّ طرف هو أنت"), Prefs.myNumbers(this), false) { v ->
                Prefs.setMyNumbers(this, v.split(Regex("[\\s,;]+")).map { Reader.digits(it) }.filter { it.length >= 8 }.distinct().joinToString(" ")); render()
            }
        }
        read.addView(label(L("With a key, each receipt you share is sent to Anthropic to be read. Without one, only Orange SMS are read, on the phone; other receipts are attached for you to fill in.", "مع المفتاح يُرسَل كل وصل تشاركه إلى Anthropic لقراءته. ودونه تُقرأ رسائل Orange فقط على الهاتف، وتُرفَق بقية الوصولات لتُدخلها يدويًّا."), 12.5f, pal.soft, false, 6), lp(WRAP, WRAP, t = dp(6)))
        col.addView(read, lp(MATCH, WRAP, t = dp(12)))

        // accounts
        val accounts = card(pal)
        accounts.addView(section(L("Accounts", "الحسابات")))
        accounts.addView(label(L("Tap one to rename it or set the balance it started with.", "اضغط على حساب لتغيير اسمه أو تحديد رصيده الافتتاحي."), 12.5f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(4)))
        for (a in book.accounts) manageRow(accounts, a.color, a.label, secret(book.balance(a.id))) { unlock { editAccount(a) } }
        addButton(accounts, L("Account", "حساب")) {
            askText(L("New account", "حساب جديد"), L("Name", "الاسم"), "", false) { name ->
                if (name.isNotEmpty()) { db.saveAccount(0L, name.take(30), Defaults.palette[book.accounts.size % Defaults.palette.size], 0L); reload() }
            }
        }
        col.addView(accounts, lp(MATCH, WRAP, t = dp(12)))

        // parties
        val parties = card(pal)
        parties.addView(section(L("Parties: who I pay or who pays me", "الجهات: من أدفع لهم أو من يدفعون لي")))
        for (p in book.parties) manageRow(parties, book.groupColor(p.group), p.name + (if (p.phones.isNotEmpty()) " ☎" else ""), if (p.dir == 2) L("income", "وارد") else book.groupName(p.group) + if (p.dir == 0) " · " + L("both", "دفع ووارد") else "") { editParty(p) }
        addButton(parties, L("Party", "جهة")) {
            askText(L("New party", "جهة جديدة"), L("Name: Ali, CIE, Netflix…", "الاسم: علي، CIE، Netflix…"), "", false) { name ->
                if (name.isNotEmpty()) pickDir(name) { dir ->
                    if (dir == 2) { db.saveParty(0L, name.take(40), book.otherGroup, 2); reload() }
                    else pickGroup(L("Group of ", "تصنيف ") + name) { g -> db.saveParty(0L, name.take(40), g, dir); reload() }
                }
            }
        }
        col.addView(parties, lp(MATCH, WRAP, t = dp(12)))

        // groups
        val groups = card(pal)
        groups.addView(section(L("Groups", "التصنيفات")))
        for (g in book.groups) manageRow(groups, g.color, g.label, book.parties.count { it.group == g.id }.toString() + L(" parties", " جهة")) {
            askText(L("Rename the group", "تغيير اسم التصنيف"), L("Name", "الاسم"), g.label, false) { name -> if (name.isNotEmpty()) { db.saveGroup(g.id, name.take(30), g.color); reload() } }
        }
        addButton(groups, L("Group", "تصنيف")) {
            askText(L("New group", "تصنيف جديد"), L("Name", "الاسم"), "", false) { name ->
                if (name.isNotEmpty()) { db.saveGroup(0L, name.take(30), Defaults.palette[(book.groups.size + 3) % Defaults.palette.size]); reload() }
            }
        }
        col.addView(groups, lp(MATCH, WRAP, t = dp(12)))

        if (book.members.isNotEmpty()) {
            val fam = card(pal)
            fam.addView(section(L("Family: who sends me their movements", "العائلة: من يرسلون لي حركاتهم")))
            for (m in book.members) manageRow(fam, pal.accent, m.name, book.shared.count { it.owner == m.id }.toString() + L(" movements", " حركة")) {
                val ps = book.parties.filter { it.dir != 2 }
                choose(m.name, listOf(L("Among my parties, it is: ", "هو من بين جهاتي: ") + (book.party(m.party)?.name ?: "—"), L("Remove and forget what was received", "إزالة وحذف ما استُلم منه"))) { which ->
                    if (which == 0) choose(m.name, ps.map { it.name }) { db.saveMember(m.id, m.uid, m.name, ps[it].id, m.updated); reload() }
                    else AlertDialog.Builder(this).setTitle(L("Remove ", "إزالة ") + m.name + L("?", "؟"))
                        .setMessage(L("Everything received from this phone is deleted here. Your own movements stay.", "سيُحذف هنا كل ما استُلم من هاتفه. حركاتك أنت تبقى."))
                        .setPositiveButton(L("Remove", "إزالة")) { _, _ -> db.deleteMember(m); viewMember = 0L; reload() }
                        .setNegativeButton(L("Cancel", "إلغاء"), null).show()
                }
            }
            col.addView(fam, lp(MATCH, WRAP, t = dp(12)))
        }

        // data
        val data = card(pal)
        data.addView(section(L("My data", "بياناتي")))
        data.addView(label(book.txs.size.toString() + L(" movements saved on this phone", " حركة محفوظة على هذا الهاتف"), 13f, pal.soft), lp(WRAP, WRAP, t = dp(6)))
        fun action(name: String, hint: String, run: () -> Unit) {
            val r = column().apply { setPadding(0, dp(12), 0, dp(12)); isClickable = true; setOnClickListener { run() } }
            r.addView(label(name, 15f, pal.accent, true))
            r.addView(label(hint, 12.5f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(4)))
            data.addView(r)
        }
        val stamp = T.iso(now)
        action(L("Export to Excel", "تصدير إلى Excel"), L("6 sheets: movements, by month, by group, by party, accounts, company", "6 أوراق: الحركات، حسب الشهر، حسب التصنيف، حسب الجهة، الحسابات، الشركة")) {
            if (book.txs.isEmpty()) toast(L("Nothing to export yet", "لا يوجد ما يُصدَّر بعد"))
            else unlock { save("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Masarif_$stamp.xlsx", REQ_XLSX) }
        }
        action(L("Export everything as a ZIP, with the invoices", "تصدير الكل في ملف ZIP مع الفواتير"), L("The Excel workbook and a folder of every photo and voice note, each named after its movement", "ملف Excel ومجلد يحوي كل الصور والتسجيلات، وكل ملف باسم حركته")) {
            if (book.txs.isEmpty()) toast(L("Nothing to export yet", "لا يوجد ما يُصدَّر بعد"))
            else unlock { save("application/zip", "Masarif_$stamp.zip", REQ_ZIP) }
        }
        action(L("Send my movements to the parent", "إرسال حركاتي إلى الوالد"), L("One file to send by WhatsApp. The parent taps it and it opens in their Masarif, under your name.", "ملف واحد يُرسَل عبر واتساب. يضغط عليه الوالد فيُفتح في Masarif عنده تحت اسمك.")) { sendFamily() }
        action(L("Save a backup", "حفظ نسخة احتياطية"), L("One file with everything, to keep in Drive or send to yourself", "ملف واحد يحوي كل شيء، احفظه في Drive أو أرسله إلى نفسك")) {
            unlock { save("application/json", "Masarif_backup_$stamp.json", REQ_BACKUP) }
        }
        action(L("Restore a backup", "استرجاع نسخة احتياطية"), L("Replaces what is on this phone by a backup file", "يستبدل ما على هذا الهاتف بمحتوى ملف النسخة")) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_RESTORE)
        }
        col.addView(data, lp(MATCH, WRAP, t = dp(12)))

        col.addView(label(L("Widget: hold the home screen › Widgets › Masarif", "الويدجت: اضغط مطوَّلًا على الشاشة الرئيسية ‹ Widgets ‹ Masarif"), 12.5f, pal.soft, false, 2), lp(WRAP, WRAP, l = dp(4), t = dp(16)))
        col.addView(label("Masarif · by Aidibi", 14f, pal.accent, true).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(MATCH, WRAP, t = dp(22)))
    }

    private fun pickGroup(titleText: String, pick: (Long) -> Unit) {
        val groups = book.groups.filter { it.id != book.feeGroup }
        choose(titleText, groups.map { it.label }) { pick(groups[it].id) }
    }

    private fun editAccount(a: Account) {
        val pct = if (a.feeBp > 0) (a.feeBp / 100.0).toString().removeSuffix(".0") + "%" + (if (a.feeFree > 0) L(" above ", " فوق ") + money(a.feeFree) else "") else L("none", "لا شيء")
        choose(a.label, listOf(L("Rename", "تغيير الاسم"), L("Real balance now: ", "الرصيد الفعلي الآن: ") + secret(book.balance(a.id)), L("Fee when money leaves it: ", "رسوم الخروج منه: ") + pct,
            L("Its numbers on receipts: ", "أرقامه في الوصولات: ") + a.ids.ifEmpty { "—" }, L("Delete", "حذف"))) { which ->
            when (which) {
                0 -> askText(L("Rename the account", "تغيير اسم الحساب"), L("Name", "الاسم"), a.label, false) { name -> if (name.isNotEmpty()) { db.saveAccount(a.id, name.take(30), a.color, a.opening); reload() } }
                2 -> askText(L("Fee of ", "رسوم ") + a.label, L("Percent, like 1 or 0.8. 0 for none.", "نسبة مئوية مثل 1 أو 0.8، و0 لإلغائها."), if (a.feeBp > 0) (a.feeBp / 100.0).toString().removeSuffix(".0") else "", false) { v ->
                    val bp = Math.round((v.replace(',', '.').replace("%", "").trim().toDoubleOrNull() ?: 0.0) * 100).toInt().coerceIn(0, 2000)
                    askText(L("Part of the amount with no fee", "الجزء المُعفى من الرسوم"), L("0 if the fee is on the whole amount", "0 إذا كانت الرسوم على كامل المبلغ"), if (a.feeFree > 0) a.feeFree.toString() else "", true) { free ->
                        db.setAccountFee(a.id, bp, if (free.isEmpty()) 0L else (parseAmount(free) ?: 0L), a.feeStep); reload()
                    }
                }
                1 -> askText(L("Real balance of ", "الرصيد الفعلي لـ ") + a.label, L("What the account shows right now", "ما يظهر في الحساب الآن"), "", true) { v ->
                    val real = if (v.isEmpty()) null else if (v.trim() == "0") 0L else parseAmount(v)
                    if (real != null) {
                        val diff = real - book.balance(a.id)
                        db.setOpening(a.id, a.opening + diff)
                        toast(if (diff == 0L) L("It already matches", "الرصيد مطابق أصلًا") else L("Corrected by ", "تم التصحيح بمقدار ") + (if (diff > 0) "+" else "−") + money(Math.abs(diff)))
                        reload()
                    }
                }
                3 -> askText(L("Numbers of ", "أرقام ") + a.label, if (a.isCard) L("The last 4 digits of the card, never the whole number", "آخر 4 أرقام من البطاقة، لا الرقم كاملًا") else L("Its phone number, its alias at the bank. A space between.", "رقم الهاتف والـ alias لدى البنك، بينها مسافة"), a.ids, false) { v ->
                    // A card keeps 4 digits only, whatever is typed.
                    val parts = v.split(Regex("[\\s,;]+")).map { it.trim() }.filter { it.isNotEmpty() }.map { p -> val d = p.filter { it.isDigit() }; if (a.isCard || (d.length == 16 && d.length == p.length && d.startsWith("4"))) d.takeLast(4) else if (d.length == p.length && d.length <= 13) Reader.digits(p) else p.take(40) }.filter { it.length >= 4 }.distinct().take(6)
                    db.setAccountIds(a.id, parts.joinToString(" ")); reload()
                }
                else -> if (db.deleteAccount(a.id)) reload() else toast(L("This account has movements, so it stays. Delete or move them first.", "لهذا الحساب حركات مسجَّلة فلا يمكن حذفه. احذفها أو انقلها أولًا."))
            }
        }
    }

    private fun dirNames(): List<String> = listOf(L("payments and income", "الدفع والوارد"), L("payments only", "الدفع فقط"), L("income only", "الوارد فقط"))

    /** Is this someone I pay, someone who pays me, or both? */
    private fun pickDir(name: String, pick: (Int) -> Unit) {
        choose(name, listOf(L("I pay them (expense)", "أدفع لها (مصروف)"), L("They pay me (income)", "تدفع لي (وارد)"), L("Both", "كلاهما"))) { which -> pick(if (which == 0) 1 else if (which == 1) 2 else 0) }
    }

    private fun editParty(p: Party) {
        choose(p.name, listOf(L("Rename", "تغيير الاسم"), L("Group: ", "التصنيف: ") + book.groupName(p.group), L("See its movements", "عرض حركاتها"), L("Shows for: ", "تظهر في: ") + dirNames()[p.dir],
            L("Phone numbers: ", "أرقام الهاتف: ") + p.phones.ifEmpty { "—" }, if (p.noFee) L("No fee on payments to it ✓", "بدون رسوم عند الدفع لها ✓") else L("Fee applies on payments to it", "تُحتسب الرسوم عند الدفع لها"), L("Delete", "حذف"))) { which ->
            when (which) {
                0 -> askText(L("Rename the party", "تغيير اسم الجهة"), L("Name", "الاسم"), p.name, false) { name -> if (name.isNotEmpty()) { db.saveParty(p.id, name.take(40), p.group, p.dir); reload() } }
                1 -> pickGroup(L("Group of ", "تصنيف ") + p.name) { g -> db.saveParty(p.id, p.name, g, p.dir); reload() }
                2 -> { clearFilter(); fParty = p.id; fPeriod = 5; go(1) }
                3 -> pickDir(p.name) { dir -> db.saveParty(p.id, p.name, p.group, dir); reload() }
                4 -> askText(L("Phone numbers of ", "أرقام هاتف ") + p.name, L("One or more, a space between", "رقم أو أكثر، بينها مسافة"), p.phones, false) { v ->
                    db.setPartyPhones(p.id, v.split(Regex("[\\s,;]+")).map { Reader.digits(it) }.filter { it.length >= 8 }.distinct().joinToString(" ")); reload()
                }
                5 -> { db.setPartyNoFee(p.id, !p.noFee); reload() }
                else -> AlertDialog.Builder(this).setTitle(L("Delete ", "حذف ") + p.name + L("?", "؟"))
                    .setMessage(L("Its movements stay, with its name as their note.", "تبقى حركاتها محفوظة ويُكتب اسمها في الملاحظة."))
                    .setPositiveButton(L("Delete", "حذف")) { _, _ -> db.deleteParty(p); reload() }
                    .setNegativeButton(L("Cancel", "إلغاء"), null).show()
            }
        }
    }

    private fun askBudget() {
        val cur = Prefs.budget(this)
        askText(L("Monthly budget", "الميزانية الشهرية"), L("Amount in $CUR, 0 for none", "المبلغ بـ $CUR، و0 لإلغائها"), if (cur > 0) cur.toString() else "", true) { v ->
            Prefs.setBudget(this, if (v.isEmpty()) 0L else (parseAmount(v) ?: 0L)); reload()
        }
    }

    private fun save(mime: String, name: String, req: Int) {
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name), req)
        } catch (e: Exception) { toast(L("No app to save files on this phone", "لا يوجد تطبيق لحفظ الملفات على هذا الهاتف")) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        try {
            when (requestCode) {
                REQ_XLSX -> {
                    contentResolver.openOutputStream(uri)?.use { Xlsx.write(db.book(), System.currentTimeMillis(), it) }
                    toast(L("Excel file saved", "تم حفظ ملف Excel"))
                    try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (e: Exception) { }
                }
                REQ_ZIP -> {
                    contentResolver.openOutputStream(uri)?.use { Share.writeExport(this, db, System.currentTimeMillis(), it) }
                    toast(L("ZIP file saved", "تم حفظ ملف ZIP"))
                }
                REQ_BACKUP -> {
                    contentResolver.openOutputStream(uri)?.use { it.write(db.toJson().toByteArray(Charsets.UTF_8)) }
                    toast(L("Backup saved", "تم حفظ النسخة الاحتياطية"))
                }
                REQ_RESTORE -> {
                    pendingRestore = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: return
                    AlertDialog.Builder(this).setTitle(L("Restore this backup?", "استرجاع هذه النسخة؟"))
                        .setMessage(L("Everything on this phone is replaced by the content of the file.", "سيُستبدل كل ما على هذا الهاتف بمحتوى الملف."))
                        .setPositiveButton(L("Replace", "استبدال")) { _, _ -> restore() }
                        .setNegativeButton(L("Cancel", "إلغاء"), null).show()
                }
            }
        } catch (e: Exception) {
            toast(L("That did not work: ", "تعذّر التنفيذ: ") + (e.message ?: ""))
        }
    }

    private fun restore() {
        val text = pendingRestore ?: return
        pendingRestore = null
        try {
            val n = db.fromJson(text)
            toast(n.toString() + L(" movements restored", " حركة تم استرجاعها"))
        } catch (e: Exception) {
            toast(L("This file is not a Masarif backup", "هذا الملف ليس نسخة احتياطية من Masarif"))
        }
        reload()
    }
}
