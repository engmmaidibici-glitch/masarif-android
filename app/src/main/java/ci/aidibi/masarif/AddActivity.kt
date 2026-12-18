package ci.aidibi.masarif

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

/** The small sheet where an expense is typed: opened by + in the app and by + on the widget. With extra "id": edits that expense. */
class AddActivity : Activity() {
    private lateinit var pal: Pal
    private lateinit var db: Db
    private var editing: Expense? = null
    private var cat = "other"
    private var catPicked = false
    private var company = false
    private var reimbursed = false
    private var ts = 0L

    private lateinit var amount: EditText
    private lateinit var note: EditText
    private lateinit var kinds: LinearLayout
    private lateinit var grid: GridLayout
    private lateinit var dateView: TextView
    private lateinit var paidBack: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Prefs.load(this)
        pal = Pal(this)
        db = Db.get(this)
        val id = intent.getLongExtra("id", 0L)
        editing = if (id > 0) db.one(id) else null
        val e = editing
        ts = b?.getLong("ts") ?: e?.ts ?: System.currentTimeMillis()
        cat = b?.getString("cat") ?: e?.cat ?: "other"
        catPicked = b?.getBoolean("picked") ?: (e != null)
        company = b?.getBoolean("company") ?: e?.company ?: intent.getBooleanExtra("company", false)
        reimbursed = b?.getBoolean("reimbursed") ?: e?.reimbursed ?: false
        build()
        if (b == null && e != null) { amount.setText(e.amount.toString()); note.setText(e.note) }
        if (e == null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            amount.requestFocus()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putLong("ts", ts); out.putString("cat", cat); out.putBoolean("picked", catPicked); out.putBoolean("company", company); out.putBoolean("reimbursed", reimbursed)
    }

    private fun field(hintText: String, sp: Float, bold: Boolean): EditText = EditText(this).apply {
        hint = hintText
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(pal.ink); setHintTextColor(alpha(pal.soft, 150))
        if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        background = shape(pal.bg, dp(16).toFloat())
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setSingleLine(true)
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    private fun build() {
        val col = column(dp(20)).apply { layoutDirection = if (Lang.ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
        col.addView(label(if (editing == null) L("New expense", "دفعة جديدة") else L("Edit expense", "تعديل الدفعة"), 19f, pal.ink, true))

        val line = row()
        amount = field("0", 28f, true).apply { inputType = InputType.TYPE_CLASS_NUMBER; imeOptions = EditorInfo.IME_ACTION_NEXT }
        line.addView(amount, lp(0, WRAP, 1f))
        line.addView(label(CUR, 15f, pal.soft, true), lp(WRAP, WRAP, l = dp(12)))
        col.addView(line, lp(MATCH, WRAP, t = dp(16)))

        note = field(L("What was it? taxi, lunch, fuel…", "شو دفعت؟ تكسي، غدا، بنزين…"), 16f, false).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_DONE) { save(); true } else false }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (catPicked) return
                    val g = Cats.guess(s?.toString() ?: "")
                    if (g != cat) { cat = g; drawCats() }
                }
            })
        }
        col.addView(note, lp(MATCH, WRAP, t = dp(10)))

        kinds = row().apply { background = shape(pal.bg, dp(100).toFloat()); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        col.addView(kinds, lp(MATCH, WRAP, t = dp(14)))
        paidBack = pill("", 0, pal.company, 14f)
        paidBack.setOnClickListener { reimbursed = !reimbursed; drawKinds() }
        col.addView(paidBack, lp(MATCH, WRAP, t = dp(8)))
        drawKinds()

        grid = GridLayout(this).apply { columnCount = 4 }
        col.addView(grid, lp(MATCH, WRAP, t = dp(12)))
        drawCats()

        dateView = pill("", pal.bg, pal.ink, 14f).apply { setOnClickListener { pickDate() } }
        col.addView(dateView, lp(WRAP, WRAP, t = dp(12)))
        drawDate()

        val buttons = row()
        if (editing != null) buttons.addView(pill(L("Delete", "حذف"), 0, pal.danger, 15f, pal.danger).apply { setOnClickListener { askDelete() } }, lp(WRAP, WRAP, r = dp(10)))
        buttons.addView(pill(L("Cancel", "إلغاء"), 0, pal.soft, 15f, pal.track).apply { setOnClickListener { finish() } }, lp(WRAP, WRAP, r = dp(10)))
        buttons.addView(pill(L("Save", "حفظ"), pal.accent, pal.onAccent, 15f).apply { setOnClickListener { save() } }, lp(0, WRAP, 1f))
        col.addView(buttons, lp(MATCH, WRAP, t = dp(18)))

        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun drawKinds() {
        kinds.removeAllViews()
        listOf(L("Personal", "شخصي") to false, "🏢 " + L("Company", "شركة") to true).forEach { (name, isCompany) ->
            val on = company == isCompany
            kinds.addView(pill(name, if (on) (if (isCompany) pal.company else pal.accent) else 0, if (on) pal.onAccent else pal.soft, 14f).apply {
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener { company = isCompany; if (!company) reimbursed = false; drawKinds() }
            }, lp(0, WRAP, 1f))
        }
        paidBack.visibility = if (company && editing != null) View.VISIBLE else View.GONE
        paidBack.text = if (reimbursed) "✓ " + L("Paid back by the company", "انقبضت من الشركة") else L("Not paid back yet · tap if it is", "بعد ما انقبضت · اكبس إذا انقبضت")
        paidBack.background = shape(if (reimbursed) pal.companySoft else 0, dp(100).toFloat(), pal.company, dp(1))
    }

    private fun drawCats() {
        grid.removeAllViews()
        for (c in Cats.all) {
            val on = c.key == cat
            val chip = column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(2), dp(8), dp(2), dp(8))
                background = shape(if (on) alpha(c.color, if (pal.night) 90 else 50) else 0, dp(14).toFloat(), if (on) c.color else 0, if (on) dp(2) else 0)
                isClickable = true
                contentDescription = c.label
                setOnClickListener { cat = c.key; catPicked = true; drawCats() }
            }
            chip.addView(label(c.emoji, 20f, pal.ink).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER })
            chip.addView(label(c.label, 11f, if (on) pal.ink else pal.soft, on).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }, lp(WRAP, WRAP, t = dp(5)))
            grid.addView(chip, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; setMargins(dp(2), dp(2), dp(2), dp(2))
            })
        }
    }

    private fun drawDate() {
        val now = System.currentTimeMillis()
        val d = T.dayStart(ts); val today = T.dayStart(now)
        dateView.text = "📅  " + when (d) {
            today -> L("Today", "اليوم")
            T.addDays(today, -1) -> L("Yesterday", "مبارح")
            else -> T.date(ts) + " " + Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)
        } + "  ▾"
    }

    private fun pickDate() {
        val c = Calendar.getInstance().apply { timeInMillis = ts }
        DatePickerDialog(this, { _, y, m, d ->
            val time = Calendar.getInstance()
            if (editing != null) time.timeInMillis = ts
            time.set(Calendar.YEAR, y); time.set(Calendar.MONTH, m); time.set(Calendar.DAY_OF_MONTH, d)
            ts = time.timeInMillis
            drawDate()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }

    private fun askDelete() {
        val e = editing ?: return
        AlertDialog.Builder(this).setTitle(L("Delete this expense?", "حذف هالدفعة؟"))
            .setMessage(e.note.ifEmpty { Cats.get(e.cat).label } + " · " + money(e.amount) + " " + CUR)
            .setPositiveButton(L("Delete", "حذف")) { _, _ -> db.delete(e.id); Widget.refresh(this); finish() }
            .setNegativeButton(L("Cancel", "إلغاء"), null).show()
    }

    private fun save() {
        val a = parseAmount(amount.text.toString())
        if (a == null) { amount.error = L("Type the amount", "اكتب المبلغ"); amount.requestFocus(); return }
        val now = System.currentTimeMillis()
        val old = editing
        val text = note.text.toString().trim().replace(Regex("\\s+"), " ").take(80)
        val paid = company && reimbursed
        val e = Expense(old?.id ?: 0L, ts, a, text, cat, company, paid, if (paid) (old?.reimbTs?.takeIf { it > 0 } ?: now) else 0L)
        val before = Summary(db.all(), now).month
        if (old == null) db.insert(e) else db.update(e)
        val after = Summary(db.all(), now).month
        val budget = Prefs.budget(this)
        val message = when {
            budget > 0 && before <= budget && after > budget -> "⚠️ " + L("You passed the monthly budget by ", "تخطيت الميزانية الشهرية بـ ") + money(after - budget)
            budget > 0 && before * 10 < budget * 8 && after * 10 >= budget * 8 -> "⚠️ " + L("80% of the monthly budget is spent. Left: ", "صرفت 80% من الميزانية. الباقي: ") + money(budget - after)
            else -> L("Saved", "انحفظت") + " · " + money(a) + (if (text.isEmpty()) "" else " · $text") + (if (company) " · " + L("Company", "شركة") else "")
        }
        Toast.makeText(this, message, if (message.startsWith("⚠️")) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        Widget.refresh(this)
        finish()
    }
}
