package ci.aidibi.masarif

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var pal: Pal
    private lateinit var db: Db
    private lateinit var content: FrameLayout
    private lateinit var nav: LinearLayout
    private lateinit var fab: TextView
    private var tab = 0
    private var statsYm = 0
    private var filter = 0            // 0 all, 1 personal, 2 company
    private val sel = HashSet<Long>() // ticked on the company screen
    private var all: List<Expense> = emptyList()
    private var now = 0L
    private var pendingRestore: String? = null

    private companion object { const val REQ_XLSX = 11; const val REQ_BACKUP = 12; const val REQ_RESTORE = 13 }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Prefs.load(this)
        pal = Pal(this)
        db = Db.get(this)
        tab = b?.getInt("tab") ?: 0
        statsYm = b?.getInt("ym") ?: T.ym(System.currentTimeMillis())
        filter = b?.getInt("filter") ?: 0
        build()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("tab", tab); out.putInt("ym", statsYm); out.putInt("filter", filter)
    }

    override fun onResume() { super.onResume(); reload() }

    private fun reload() {
        all = db.all()
        sel.retainAll(all.filter { it.company && !it.reimbursed }.map { it.id }.toSet())
        render()
        Widget.refresh(this)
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
        fab = label("+", 30f, pal.onAccent).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = shape(pal.accent, dp(20).toFloat()); elevation = dp(6).toFloat()
            contentDescription = L("Add an expense", "ضيف دفعة")
            setOnClickListener { startActivity(Intent(this@MainActivity, AddActivity::class.java).putExtra("company", tab == 2)) }
        }
        frame.addView(fab, FrameLayout.LayoutParams(dp(60), dp(60), Gravity.BOTTOM or Gravity.END).apply { marginEnd = dp(18); bottomMargin = dp(18) })
        root.addView(frame, lp(MATCH, 0, 1f))
        nav = row().apply { setBackgroundColor(pal.card); setPadding(dp(6), dp(6), dp(6), dp(8)) }
        root.addView(nav, lp(MATCH, WRAP))
        setContentView(root)
    }

    private fun renderNav() {
        nav.removeAllViews()
        val items = listOf("🏠" to L("Home", "الرئيسية"), "📊" to L("Stats", "إحصائيات"), "🏢" to L("Company", "الشركة"), "⚙️" to L("Settings", "إعدادات"))
        items.forEachIndexed { i, (icon, name) ->
            val on = i == tab
            val item = column().apply { gravity = Gravity.CENTER_HORIZONTAL; isClickable = true; setOnClickListener { tab = i; render() } }
            item.addView(label(icon, 18f, pal.ink).apply {
                gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                background = shape(if (on) pal.accentSoft else 0, dp(16).toFloat())
            }, lp(dp(56), dp(32)))
            item.addView(label(name, 12f, if (on) pal.accent else pal.soft, on).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(WRAP, WRAP, t = dp(4)))
            nav.addView(item, lp(0, WRAP, 1f))
        }
    }

    private fun render() {
        now = System.currentTimeMillis()
        content.removeAllViews()
        val col = column().apply { setPadding(dp(16), dp(18), dp(16), dp(96)) }
        when (tab) { 0 -> home(col); 1 -> stats(col); 2 -> company(col); else -> settings(col) }
        // On a wide screen (an unfolded Fold, a tablet, landscape) the column stays readable and centred.
        val wide = resources.displayMetrics.widthPixels > dp(680)
        content.addView(ScrollView(this).apply {
            addView(col, FrameLayout.LayoutParams(if (wide) dp(640) else MATCH, WRAP, Gravity.CENTER_HORIZONTAL))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        fab.visibility = if (tab == 3) View.GONE else View.VISIBLE
        renderNav()
    }

    // ---------- shared parts ----------

    private fun title(text: String): TextView = label(text, 22f, pal.ink, true)
    private fun section(text: String): TextView = label(text, 14f, pal.soft, true)

    private fun edit(e: Expense) { startActivity(Intent(this, AddActivity::class.java).putExtra("id", e.id)) }

    /** One expense: its category tile, what it was over category and day, the amount at the end. check: a tick box before it. */
    private fun expRow(e: Expense, check: Boolean? = null, metaText: String? = null, onClick: () -> Unit): LinearLayout {
        val cat = Cats.get(e.cat)
        val r = row().apply { setPadding(0, dp(9), 0, dp(9)); isClickable = true; setOnClickListener { onClick() } }
        if (check != null) r.addView(label(if (check) "✓" else "", 14f, pal.onAccent, true).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = if (check) shape(pal.company, dp(8).toFloat()) else shape(0, dp(8).toFloat(), pal.soft, dp(2))
            contentDescription = if (check) L("Ticked", "معلّم") else L("Not ticked", "مش معلّم")
        }, lp(dp(26), dp(26), r = dp(12)))
        r.addView(label(cat.emoji, 18f, pal.ink).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = shape(alpha(cat.color, if (pal.night) 70 else 40), dp(14).toFloat())
        }, lp(dp(42), dp(42), r = dp(12)))
        val mid = column()
        mid.addView(label(e.note.ifEmpty { cat.label }, 15f, pal.ink, true))
        val meta = metaText ?: (cat.label + " · " + T.nice(e.ts, now) + if (e.company) " · " + L("Company", "شركة") else "")
        mid.addView(label(meta, 12.5f, if (e.company && metaText == null) pal.company else pal.soft), lp(WRAP, WRAP, t = dp(5)))
        r.addView(mid, lp(0, WRAP, 1f))
        r.addView(label(money(e.amount), 15f, if (e.company) pal.company else pal.ink, true), lp(WRAP, WRAP, l = dp(10)))
        return r
    }

    private fun emptyCard(icon: String, text: String): LinearLayout = card(pal).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(16), dp(28), dp(16), dp(28))
        addView(label(icon, 34f, pal.ink).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER })
        addView(label(text, 15f, pal.soft, false, 3).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(WRAP, WRAP, t = dp(10)))
    }

    private fun stat(name: String, value: String, color: Int = pal.ink): LinearLayout = card(pal).apply {
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(label(name, 12.5f, pal.soft))
        addView(label(value, 17f, color, true), lp(WRAP, WRAP, t = dp(6)))
    }

    private fun bars(values: LongArray, labels: Array<String>, highlight: Int, color: Int = pal.accent, future: Int = Int.MAX_VALUE, h: Int = 120): BarsView =
        BarsView(this, pal).apply { this.values = values; this.labels = labels; this.highlight = highlight; this.color = color; this.future = future; layoutParams = lp(MATCH, dp(h), t = dp(12)) }

    // ---------- home ----------

    private fun home(col: LinearLayout) {
        val s = Summary(all, now)
        val budget = Prefs.budget(this)

        val hero = card(pal, pal.hero).apply { setPadding(dp(20), dp(20), dp(20), dp(20)) }
        hero.addView(label(L("My spending in ", "مصروفي بشهر ") + T.monthName(s.ym), 14f, pal.onHeroSoft))
        val line = row().apply { gravity = Gravity.BOTTOM }
        line.addView(label(money(s.month), 40f, pal.onHero, true))
        line.addView(label(CUR, 15f, pal.onHeroSoft), lp(WRAP, WRAP, l = dp(8), b = dp(6)))
        hero.addView(line, lp(WRAP, WRAP, t = dp(8)))
        if (budget > 0) {
            val share = s.month.toFloat() / budget
            val tone = (if (share >= 1f) 0xFFFF9B8F else if (share >= 0.8f) 0xFFFFC76B else 0xFF8FE3B4).toInt()
            hero.addView(meter(share, tone, alpha(0xFFFFFFFF.toInt(), 46), 10), lp(MATCH, WRAP, t = dp(16)))
            val text = if (s.month > budget) L("Over the budget by ", "فوق الميزانية بـ ") + money(s.month - budget)
            else money(budget - s.month) + L(" left of ", " باقي من ") + money(budget) + " · " + Math.round(share * 100) + "%"
            hero.addView(label(text, 13f, if (share >= 0.8f) tone else pal.onHeroSoft, share >= 0.8f), lp(WRAP, WRAP, t = dp(8)))
        } else {
            hero.addView(label(L("Set a monthly budget ›", "حدّد ميزانية شهرية ‹"), 13f, pal.onHeroSoft).apply { setOnClickListener { askBudget() } }, lp(WRAP, WRAP, t = dp(12)))
        }
        col.addView(hero, lp(MATCH, WRAP))

        val stats = row()
        stats.addView(stat(L("Today", "اليوم"), money(s.today)), lp(0, WRAP, 1f))
        stats.addView(stat(L("This week", "هالأسبوع"), money(s.week)), lp(0, WRAP, 1f, l = dp(10)))
        stats.addView(stat(L("Per day", "معدّل اليوم"), money(s.perDay)), lp(0, WRAP, 1f, l = dp(10)))
        col.addView(stats, lp(MATCH, WRAP, t = dp(12)))

        if (all.any { it.company }) {
            val c = card(pal, pal.companySoft).apply { isClickable = true; setOnClickListener { tab = 2; render() } }
            val top = row()
            top.addView(label("🏢  " + L("The company owes me", "إلي عند الشركة"), 14f, pal.company, true), lp(0, WRAP, 1f))
            top.addView(label(L("›", "‹"), 20f, pal.company, true))
            c.addView(top)
            c.addView(label(money(s.owed) + " " + CUR, 24f, pal.company, true), lp(WRAP, WRAP, t = dp(8)))
            c.addView(label(if (s.owedList.isEmpty()) L("All paid back", "كلو انقبض") else s.owedList.size.toString() + L(" payments waiting", " دفعة ناطرة"), 13f, pal.soft), lp(WRAP, WRAP, t = dp(6)))
            col.addView(c, lp(MATCH, WRAP, t = dp(12)))
        }

        val day0 = T.dayStart(now)
        val days = (13 downTo 0).map { T.addDays(day0, -it) }
        val per = all.filter { !it.company && it.ts >= days[0] }.groupBy { T.dayStart(it.ts) }.mapValues { (_, v) -> v.sumOf { it.amount } }
        val chart = card(pal)
        chart.addView(section(L("Last 14 days", "آخر 14 يوم")))
        chart.addView(bars(LongArray(14) { per[days[it]] ?: 0L }, Array(14) { T.dayOfMonth(days[it]).toString() }, 13))
        col.addView(chart, lp(MATCH, WRAP, t = dp(12)))

        col.addView(section(L("Latest", "آخر الدفعات")), lp(WRAP, WRAP, l = dp(4), t = dp(22), b = dp(8)))
        if (all.isEmpty()) {
            col.addView(emptyCard("🧾", L("No expenses yet.\nTap + and type the amount and what it was.", "ما في مصاريف بعد.\nاكبس + واكتب المبلغ وشو دفعت.")), lp(MATCH, WRAP))
        } else {
            val list = card(pal).apply { setPadding(dp(14), dp(6), dp(14), dp(6)) }
            all.take(15).forEach { e -> list.addView(expRow(e) { edit(e) }) }
            col.addView(list, lp(MATCH, WRAP))
            if (all.size > 15) col.addView(label(L("See every month in Stats ›", "كل الأشهر بالإحصائيات ‹"), 13f, pal.accent, true).apply { setOnClickListener { tab = 1; render() } }, lp(WRAP, WRAP, l = dp(4), t = dp(12)))
        }
    }

    // ---------- stats ----------

    private fun stats(col: LinearLayout) {
        val nowYm = T.ym(now)
        val head = row()
        fun arrow(text: String, step: Int, on: Boolean) = label(text, 24f, if (on) pal.accent else pal.track, true).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = shape(pal.card, dp(14).toFloat())
            if (on) setOnClickListener { statsYm += step; render() }
        }
        head.addView(arrow(L("‹", "›"), -1, true), lp(dp(44), dp(44)))
        head.addView(title(T.monthYear(statsYm)).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(0, WRAP, 1f))
        head.addView(arrow(L("›", "‹"), 1, statsYm < nowYm), lp(dp(44), dp(44)))
        col.addView(head, lp(MATCH, WRAP))

        val seg = row().apply { background = shape(pal.card, dp(100).toFloat()); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        listOf(L("All", "الكل"), L("Personal", "شخصي"), L("Company", "شركة")).forEachIndexed { i, name ->
            val on = filter == i
            seg.addView(pill(name, if (on) (if (i == 2) pal.company else pal.accent) else 0, if (on) pal.onAccent else pal.soft, 14f).apply {
                setPadding(dp(8), dp(9), dp(8), dp(9)); setOnClickListener { filter = i; render() }
            }, lp(0, WRAP, 1f))
        }
        col.addView(seg, lp(MATCH, WRAP, t = dp(14)))

        fun keep(e: Expense) = filter == 0 || (filter == 1 && !e.company) || (filter == 2 && e.company)
        val pool = all.filter { keep(it) }
        val m0 = T.monthStart(statsYm); val m1 = T.monthStart(statsYm + 1)
        val list = pool.filter { it.ts in m0 until m1 }
        val total = list.sumOf { it.amount }
        val prev = pool.filter { it.ts >= T.monthStart(statsYm - 1) && it.ts < m0 }.sumOf { it.amount }
        val tone = if (filter == 2) pal.company else pal.accent
        val dim = T.daysInMonth(statsYm)
        val daysSoFar = if (statsYm == nowYm) T.dayOfMonth(now) else dim

        val sum = card(pal)
        sum.addView(label(L("Total", "المجموع"), 13f, pal.soft))
        val line = row().apply { gravity = Gravity.BOTTOM }
        line.addView(label(money(total), 32f, tone, true))
        line.addView(label(CUR, 14f, pal.soft), lp(WRAP, WRAP, l = dp(8), b = dp(5)))
        sum.addView(line, lp(WRAP, WRAP, t = dp(6)))
        val vs = if (prev > 0 && total > 0) {
            val pct = Math.round((total - prev) * 100.0 / prev)
            " · " + (if (pct >= 0) "▲ " else "▼ ") + Math.abs(pct) + "% " + L("vs ", "عن ") + T.monthShort(statsYm - 1)
        } else ""
        sum.addView(label(list.size.toString() + L(" payments", " دفعة") + " · " + money(total / daysSoFar) + L(" a day", " باليوم") + vs, 13f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(8)))
        col.addView(sum, lp(MATCH, WRAP, t = dp(14)))

        if (list.isEmpty()) {
            col.addView(emptyCard("📭", L("Nothing recorded this month.", "ما في شي مسجّل بهالشهر.")), lp(MATCH, WRAP, t = dp(12)))
        } else {
            val byCat = Cats.all.map { c -> c to list.filter { it.cat == c.key }.sumOf { it.amount } }.filter { it.second > 0 }.sortedByDescending { it.second }
            val cats = card(pal)
            cats.addView(section(L("By category", "حسب التصنيف")))
            for ((c, v) in byCat) {
                val r = row()
                r.addView(label(c.emoji + "  " + c.label, 15f, pal.ink, true), lp(0, WRAP, 1f))
                r.addView(label(money(v), 15f, pal.ink, true))
                r.addView(label(Math.round(v * 100.0 / total).toString() + "%", 13f, pal.soft).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_END }, lp(dp(42), WRAP))
                cats.addView(r, lp(MATCH, WRAP, t = dp(14)))
                cats.addView(meter(v.toFloat() / byCat[0].second, c.color, pal.track), lp(MATCH, WRAP, t = dp(7)))
            }
            col.addView(cats, lp(MATCH, WRAP, t = dp(12)))

            val perDay = LongArray(dim)
            list.forEach { perDay[T.dayOfMonth(it.ts) - 1] += it.amount }
            val daily = card(pal)
            daily.addView(section(L("Day by day", "يوم بيوم")))
            val top = perDay.indices.maxByOrNull { perDay[it] } ?: 0
            daily.addView(label(L("Highest: ", "أعلى يوم: ") + (top + 1) + " " + T.monthShort(statsYm) + " · " + money(perDay[top]), 13f, pal.soft), lp(WRAP, WRAP, t = dp(6)))
            daily.addView(bars(perDay, Array(dim) { (it + 1).toString() }, if (statsYm == nowYm) T.dayOfMonth(now) - 1 else top, tone, if (statsYm == nowYm) T.dayOfMonth(now) else Int.MAX_VALUE))
            col.addView(daily, lp(MATCH, WRAP, t = dp(12)))
        }

        val six = (5 downTo 0).map { statsYm - it }
        val months = card(pal)
        months.addView(section(L("Last 6 months", "آخر 6 أشهر")))
        val mv = LongArray(6) { i -> pool.filter { it.ts >= T.monthStart(six[i]) && it.ts < T.monthStart(six[i] + 1) }.sumOf { it.amount } }
        months.addView(bars(mv, Array(6) { if (Lang.ar) (six[it] % 12 + 1).toString() + "/" + (six[it] / 12 % 100) else T.monthShort(six[it]) }, 5, tone, h = 110))
        val nz = mv.filter { it > 0 }
        if (nz.size > 1) months.addView(label(L("Monthly average: ", "معدّل الشهر: ") + money(nz.sum() / nz.size), 13f, pal.soft), lp(WRAP, WRAP, t = dp(8)))
        col.addView(months, lp(MATCH, WRAP, t = dp(12)))

        if (list.isNotEmpty()) {
            col.addView(section(L("All payments of the month", "كل دفعات الشهر")), lp(WRAP, WRAP, l = dp(4), t = dp(22), b = dp(8)))
            val rows = card(pal).apply { setPadding(dp(14), dp(6), dp(14), dp(6)) }
            list.take(200).forEach { e -> rows.addView(expRow(e) { edit(e) }) }
            col.addView(rows, lp(MATCH, WRAP))
        }
    }

    // ---------- company ----------

    private fun company(col: LinearLayout) {
        val s = Summary(all, now)
        col.addView(title(L("Company money", "مصاري الشركة")))
        col.addView(label(L("What I paid for the company and get back later.", "اللي دفعتو عن الشركة وبرجع بقبضو."), 13.5f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(6)))

        val hero = card(pal, pal.companySoft).apply { setPadding(dp(20), dp(18), dp(20), dp(18)) }
        hero.addView(label(L("Still to get back", "بعد بدي إقبض"), 14f, pal.company, true))
        val line = row().apply { gravity = Gravity.BOTTOM }
        line.addView(label(money(s.owed), 36f, pal.company, true))
        line.addView(label(CUR, 14f, pal.soft), lp(WRAP, WRAP, l = dp(8), b = dp(6)))
        hero.addView(line, lp(WRAP, WRAP, t = dp(8)))
        hero.addView(label(s.owedList.size.toString() + L(" payments waiting", " دفعة ناطرة") + " · " + L("this month: ", "هالشهر: ") + money(s.companyMonth), 13f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(8)))
        col.addView(hero, lp(MATCH, WRAP, t = dp(14)))

        if (s.owedList.isEmpty()) {
            col.addView(emptyCard("✅", if (all.any { it.company }) L("Everything is paid back.", "كل شي انقبض.") else L("Nothing yet.\nWhen you add an expense, choose \"Company\".", "ما في شي بعد.\nلما تضيف دفعة اختار \"شركة\".")), lp(MATCH, WRAP, t = dp(12)))
        } else {
            val picked = s.owedList.filter { it.id in sel }
            val pickedSum = picked.sumOf { it.amount }
            val allOn = picked.size == s.owedList.size
            val bar = row()
            bar.addView(pill(if (allOn) L("Untick all", "شيل الكل") else L("Tick all", "علّم الكل"), 0, pal.company, 14f, pal.company).apply {
                setOnClickListener { if (allOn) sel.clear() else sel.addAll(s.owedList.map { it.id }); render() }
            }, lp(WRAP, WRAP))
            bar.addView(pill(if (picked.isEmpty()) L("Tick what you got back", "علّم اللي قبضتو") else L("Got back ", "قبضت ") + money(pickedSum), if (picked.isEmpty()) pal.track else pal.company, if (picked.isEmpty()) pal.soft else pal.onAccent, 14f).apply {
                if (picked.isNotEmpty()) setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(L("Mark as paid back?", "علّمهن مقبوضين؟"))
                        .setMessage(picked.size.toString() + L(" payments · ", " دفعة · ") + money(pickedSum) + " " + CUR)
                        .setPositiveButton(L("Yes", "إي")) { _, _ -> db.setReimbursed(picked.map { it.id }, true, System.currentTimeMillis()); sel.clear(); reload() }
                        .setNegativeButton(L("Cancel", "إلغاء"), null).show()
                }
            }, lp(0, WRAP, 1f, l = dp(10)))
            col.addView(bar, lp(MATCH, WRAP, t = dp(14)))

            val rows = card(pal).apply { setPadding(dp(14), dp(6), dp(14), dp(6)) }
            s.owedList.forEach { e ->
                rows.addView(expRow(e, e.id in sel, Cats.get(e.cat).label + " · " + T.nice(e.ts, now)) { if (!sel.add(e.id)) sel.remove(e.id); render() }.apply {
                    setOnLongClickListener { edit(e); true }
                })
            }
            col.addView(rows, lp(MATCH, WRAP, t = dp(12)))
            col.addView(label(L("Tap to tick · hold to edit", "كبسة للتعليم · كبسة طويلة للتعديل"), 12.5f, pal.soft), lp(WRAP, WRAP, l = dp(4), t = dp(8)))
        }

        val done = all.filter { it.company && it.reimbursed }.sortedByDescending { it.reimbTs }
        if (done.isNotEmpty()) {
            col.addView(section(L("Paid back", "انقبضو") + " · " + money(done.sumOf { it.amount })), lp(WRAP, WRAP, l = dp(4), t = dp(22), b = dp(8)))
            val rows = card(pal).apply { setPadding(dp(14), dp(6), dp(14), dp(6)) }
            done.take(40).forEach { e ->
                rows.addView(expRow(e, null, L("Paid ", "دفعت ") + T.date(e.ts) + " · " + L("got back ", "قبضت ") + T.date(e.reimbTs)) {
                    AlertDialog.Builder(this)
                        .setTitle(e.note.ifEmpty { Cats.get(e.cat).label } + " · " + money(e.amount))
                        .setItems(arrayOf(L("Not paid back after all", "رجّعها مش مقبوضة"), L("Edit", "تعديل"))) { _, which ->
                            if (which == 0) { db.setReimbursed(listOf(e.id), false, 0L); reload() } else edit(e)
                        }.show()
                })
            }
            col.addView(rows, lp(MATCH, WRAP))
        }
    }

    // ---------- settings ----------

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

        val budget = Prefs.budget(this)
        val b = card(pal)
        b.addView(section(L("Monthly budget (personal)", "الميزانية الشهرية (شخصي)")))
        b.addView(label(if (budget > 0) money(budget) + " " + CUR else L("Not set", "مش محددة"), 22f, pal.ink, true), lp(WRAP, WRAP, t = dp(10)))
        b.addView(label(L("You get a warning at 80% and when you pass it.", "بيطلعلك تنبيه عند 80% ولما تتخطاها."), 13f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(6)))
        b.addView(pill(L("Change", "تغيير"), pal.accentSoft, pal.accent, 14f).apply { setOnClickListener { askBudget() } }, lp(WRAP, WRAP, t = dp(12)))
        col.addView(b, lp(MATCH, WRAP, t = dp(12)))

        val data = card(pal)
        data.addView(section(L("My data", "معلوماتي")))
        data.addView(label(all.size.toString() + L(" payments saved on this phone", " دفعة محفوظة عالتلفون"), 13f, pal.soft), lp(WRAP, WRAP, t = dp(6)))
        fun action(icon: String, name: String, hint: String, run: () -> Unit) {
            val r = row().apply { setPadding(0, dp(12), 0, dp(12)); isClickable = true; setOnClickListener { run() } }
            r.addView(label(icon, 18f, pal.ink).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; background = shape(pal.accentSoft, dp(14).toFloat()) }, lp(dp(42), dp(42), r = dp(12)))
            val mid = column()
            mid.addView(label(name, 15f, pal.ink, true))
            mid.addView(label(hint, 12.5f, pal.soft, false, 2), lp(WRAP, WRAP, t = dp(4)))
            r.addView(mid, lp(0, WRAP, 1f))
            data.addView(r)
        }
        val stamp = T.iso(now)
        action("📗", L("Export to Excel", "تصدير Excel"), L("4 sheets: all payments, by month, by category, company", "4 صفحات: كل الدفعات، حسب الشهر، حسب التصنيف، الشركة")) {
            if (all.isEmpty()) toast(L("Nothing to export yet", "ما في شي للتصدير بعد"))
            else save("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Masarif_$stamp.xlsx", REQ_XLSX)
        }
        action("💾", L("Save a backup", "حفظ نسخة احتياطية"), L("One file with everything, to keep in Drive or send to yourself", "ملف واحد فيه كل شي، خلّيه عالـ Drive أو ابعتو لحالك")) {
            save("application/json", "Masarif_backup_$stamp.json", REQ_BACKUP)
        }
        action("📥", L("Restore a backup", "استرجاع نسخة احتياطية"), L("Pick a backup file saved before", "اختار ملف نسخة محفوظ من قبل")) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_RESTORE)
        }
        col.addView(data, lp(MATCH, WRAP, t = dp(12)))

        col.addView(label(L("Widget: hold the home screen › Widgets › Masarif", "الويدجت: كبسة طويلة عالشاشة الرئيسية ‹ Widgets ‹ Masarif"), 12.5f, pal.soft, false, 2), lp(WRAP, WRAP, l = dp(4), t = dp(16)))
    }

    private fun askBudget() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = L("Amount in $CUR, 0 for none", "المبلغ بالـ $CUR، 0 لإلغائها")
            val cur = Prefs.budget(this@MainActivity)
            if (cur > 0) { setText(cur.toString()); setSelection(text.length) }
        }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(input) }
        AlertDialog.Builder(this).setTitle(L("Monthly budget", "الميزانية الشهرية")).setView(box)
            .setPositiveButton(L("Save", "حفظ")) { _, _ ->
                Prefs.setBudget(this, (if (input.text.isBlank()) 0L else parseAmount(input.text.toString())) ?: 0L)
                reload()
            }
            .setNegativeButton(L("Cancel", "إلغاء"), null).show()
    }

    private fun toast(text: String) { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }

    private fun save(mime: String, name: String, req: Int) {
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name), req)
        } catch (e: Exception) { toast(L("No app to save files on this phone", "ما في تطبيق لحفظ الملفات عالتلفون")) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        try {
            when (requestCode) {
                REQ_XLSX -> {
                    contentResolver.openOutputStream(uri)?.use { Xlsx.write(db.all(), System.currentTimeMillis(), it) }
                    toast(L("Excel file saved", "انحفظ ملف الـ Excel"))
                    try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (e: Exception) { }
                }
                REQ_BACKUP -> {
                    contentResolver.openOutputStream(uri)?.use { it.write(db.toJson().toByteArray(Charsets.UTF_8)) }
                    toast(L("Backup saved", "انحفظت النسخة"))
                }
                REQ_RESTORE -> {
                    val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: return
                    pendingRestore = text
                    AlertDialog.Builder(this).setTitle(L("Restore this backup?", "استرجاع هالنسخة؟"))
                        .setMessage(L("Add: keeps what is on the phone and adds what is missing.\nReplace: erases what is on the phone first.", "إضافة: بيخلّي اللي عالتلفون وبيزيد الناقص.\nاستبدال: بيمحي اللي عالتلفون بالأول."))
                        .setPositiveButton(L("Add", "إضافة")) { _, _ -> restore(false) }
                        .setNeutralButton(L("Replace", "استبدال")) { _, _ -> restore(true) }
                        .setNegativeButton(L("Cancel", "إلغاء"), null).show()
                }
            }
        } catch (e: Exception) {
            toast(L("That did not work: ", "ما مشي الحال: ") + (e.message ?: ""))
        }
    }

    private fun restore(replace: Boolean) {
        val text = pendingRestore ?: return
        pendingRestore = null
        try {
            val n = db.fromJson(text, replace)
            toast(n.toString() + L(" payments restored", " دفعة رجعت"))
        } catch (e: Exception) {
            toast(L("This file is not a Masarif backup", "هالملف مش نسخة من مصاريف"))
        }
        reload()
    }
}
