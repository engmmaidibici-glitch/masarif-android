package ci.aidibi.masarif

import java.io.OutputStream
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a real .xlsx with no library: 6 sheets (movements, by month, by group, by party, accounts, company money).
 * Header colours say where a column comes from: blue = what was typed, green = how it is classified,
 * orange = company money and its reimbursement.
 */
object Xlsx {
    // style ids (cellXfs)
    private const val H_BLUE = 1; private const val H_GREEN = 2; private const val H_ORANGE = 3
    private const val TXT = 4; private const val NUM = 5; private const val DATE = 6; private const val TIME = 7
    private const val TOT_TXT = 8; private const val TOT_NUM = 9

    private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .filter { it == '\n' || it == '\t' || it >= ' ' }

    private fun col(i: Int): String { var n = i; var s = ""; while (true) { s = ('A' + n % 26) + s; n = n / 26 - 1; if (n < 0) break }; return s }

    private class Sheet(val name: String, val widths: List<Int>) {
        val rows = ArrayList<String>()
        var filterCols = 0
        fun row(vararg cells: String) { val r = rows.size + 1; rows.add("<row r=\"$r\">" + cells.mapIndexed { i, c -> c.replaceFirst("@REF", col(i) + r) }.joinToString("") + "</row>") }
    }

    private fun s(text: String, style: Int = TXT) = "<c r=\"@REF\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(text)}</t></is></c>"
    private fun n(v: Long, style: Int = NUM) = "<c r=\"@REF\" s=\"$style\"><v>$v</v></c>"
    private fun d(v: Double, style: Int) = "<c r=\"@REF\" s=\"$style\"><v>$v</v></c>"
    private fun f(formula: String, cached: Long, style: Int = TOT_NUM) = "<c r=\"@REF\" s=\"$style\"><f>$formula</f><v>$cached</v></c>"
    private fun blank(style: Int = TOT_TXT) = "<c r=\"@REF\" s=\"$style\"/>"

    private fun serial(ts: Long): Double = (ts + TimeZone.getDefault().getOffset(ts)) / 86_400_000.0 + 25569.0

    fun write(book: Book, now: Long, out: OutputStream, attNames: Map<Long, List<String>> = emptyMap()) {
        val list = book.txs.sortedBy { it.ts }
        val yes = L("Yes", "نعم"); val no = L("Not yet", "ليس بعد")
        val personal = L("Personal", "شخصي"); val company = L("Company", "الشركة")
        val total = L("Total", "المجموع")
        val cur = "($CUR)"

        // 1. every movement
        val s1 = Sheet(L("Movements", "الحركات"), listOf(13, 8, 12, 14, 12, 16, 16, 20, 22, 30, 12, 13, 14, 18, 40))
        s1.row(s(L("Date", "التاريخ"), H_BLUE), s(L("Time", "الوقت"), H_BLUE), s(L("Type", "النوع"), H_BLUE), s(L("Amount $cur", "المبلغ $cur"), H_BLUE), s(L("Fee $cur", "الرسوم $cur"), H_BLUE),
            s(L("Account", "الحساب"), H_BLUE), s(L("To account", "إلى حساب"), H_BLUE), s(L("Party", "الجهة"), H_BLUE), s(L("Note", "ملاحظة"), H_BLUE),
            s(L("Group", "التصنيف"), H_GREEN), s(L("Personal / Company", "شخصي / الشركة"), H_GREEN),
            s(L("Reimbursed", "تم الاسترداد"), H_ORANGE), s(L("Reimbursed on", "تاريخ الاسترداد"), H_ORANGE), s(L("Recorded at", "وقت التسجيل"), H_BLUE), s(L("Attachments (files in the Invoices folder)", "المرفقات (ملفات في مجلد الفواتير)"), H_BLUE))
        for (t in list) {
            val day = Math.floor(serial(t.ts))
            s1.row(d(day, DATE), d(serial(t.ts) - day, TIME), s(typeName(t.type)), n(t.amount), if (t.fee > 0) n(t.fee) else s(""),
                s(book.accName(t.acc)), s(if (t.type == TRF) book.accName(t.toAcc) else ""), s(book.party(t.party)?.name ?: ""), s(t.note),
                s(if (t.type == EXP) book.groupName(t.group) else ""), s(if (t.type == TRF || isDebt(t.type)) "" else if (t.company) company else personal),
                if (t.type == EXP && t.company) s(if (t.reimbursed) yes else no) else s(""),
                if (t.reimbursed && t.reimbTs > 0) d(Math.floor(serial(t.reimbTs)), DATE) else s(""), s(T.iso(t.created) + " " + T.time(t.created)), s((attNames[t.id] ?: emptyList()).joinToString(", ")))
        }
        s1.filterCols = 15

        // 2. by month
        val s2 = Sheet(L("By month", "حسب الشهر"), listOf(22, 18, 16, 20, 16, 12))
        s2.row(s(L("Month", "الشهر"), H_BLUE), s(L("My spending", "مصروفي"), H_GREEN), s(L("Paid for the company", "مدفوع عن الشركة"), H_ORANGE),
            s(L("Company, not paid back", "الشركة - لم يُستردّ"), H_ORANGE), s(L("Income", "الوارد"), H_BLUE), s(L("Movements", "عدد الحركات"), H_BLUE))
        val months = list.groupBy { T.ym(it.ts) }.toSortedMap()
        val spendByMonth = book.spends.groupBy { T.ym(it.tx.ts) }
        var tp = 0L; var tc = 0L; var tOwed = 0L; var ti = 0L
        for ((ym, ts) in months) {
            val sp = spendByMonth[ym] ?: emptyList()
            val p = sp.filter { !it.tx.company }.sumOf { it.amount }; val c = sp.filter { it.tx.company }.sumOf { it.amount }
            val o = ts.filter { it.type == EXP && it.company && !it.reimbursed }.sumOf { it.amount + it.fee }; val i = ts.filter { it.type == INC }.sumOf { it.amount }
            tp += p; tc += c; tOwed += o; ti += i
            s2.row(s(T.monthYear(ym)), n(p), n(c), n(o), n(i), n(ts.size.toLong()))
        }
        if (months.isNotEmpty()) {
            val e = months.size + 1
            s2.row(s(total, TOT_TXT), f("SUM(B2:B$e)", tp), f("SUM(C2:C$e)", tc), f("SUM(D2:D$e)", tOwed), f("SUM(E2:E$e)", ti), f("SUM(F2:F$e)", list.size.toLong()))
        }

        // 3. my spending by group, this month and all time
        val nowYm = T.ym(now)
        val s3 = Sheet(L("By group", "حسب التصنيف"), listOf(28, 20, 18, 12))
        s3.row(s(L("Group", "التصنيف"), H_GREEN), s(T.monthYear(nowYm), H_BLUE), s(L("All time", "كل الفترة"), H_BLUE), s(L("Movements", "عدد الحركات"), H_BLUE))
        val byGroup = book.personal.groupBy { it.group }.entries.sortedByDescending { e -> e.value.sumOf { it.amount } }
        for ((g, sp) in byGroup) s3.row(s(book.groupName(g)), n(sp.filter { T.ym(it.tx.ts) == nowYm }.sumOf { it.amount }), n(sp.sumOf { it.amount }), n(sp.size.toLong()))
        if (byGroup.isNotEmpty()) {
            val e = byGroup.size + 1
            s3.row(s(total, TOT_TXT), f("SUM(B2:B$e)", book.personal.filter { T.ym(it.tx.ts) == nowYm }.sumOf { it.amount }), f("SUM(C2:C$e)", book.personal.sumOf { it.amount }), f("SUM(D2:D$e)", book.personal.size.toLong()))
        }

        // 4. by party: what was paid to each, what came from each
        val s4 = Sheet(L("By party", "حسب الجهة"), listOf(26, 26, 18, 18, 18, 12))
        s4.row(s(L("Party", "الجهة"), H_BLUE), s(L("Group", "التصنيف"), H_GREEN), s(T.monthYear(nowYm), H_BLUE), s(L("Paid, all time", "المدفوع - كل الفترة"), H_BLUE),
            s(L("Received, all time", "الوارد - كل الفترة"), H_BLUE), s(L("Movements", "عدد الحركات"), H_BLUE))
        val byParty = list.filter { it.party != 0L && (it.type == EXP || it.type == INC) }.groupBy { it.party }.entries.sortedByDescending { e -> e.value.filter { it.type == EXP }.sumOf { it.amount } }
        for ((pid, ts) in byParty) {
            val p = book.party(pid) ?: continue
            s4.row(s(p.name), s(book.groupName(p.group)), n(ts.filter { it.type == EXP && T.ym(it.ts) == nowYm }.sumOf { it.amount }), n(ts.filter { it.type == EXP }.sumOf { it.amount }),
                n(ts.filter { it.type == INC }.sumOf { it.amount }), n(ts.size.toLong()))
        }

        // 5. accounts
        val s5 = Sheet(L("Accounts", "الحسابات"), listOf(22, 18, 18, 18, 18))
        s5.row(s(L("Account", "الحساب"), H_BLUE), s(L("Opening balance", "الرصيد الافتتاحي"), H_BLUE), s(L("In", "الداخل"), H_GREEN), s(L("Out", "الخارج"), H_ORANGE), s(L("Balance", "الرصيد"), H_BLUE))
        var tb = 0L
        for (a in book.accounts) {
            val inn = list.filter { (isIn(it.type) && it.acc == a.id) || (it.type == TRF && it.toAcc == a.id) }.sumOf { it.amount }
            val outt = list.filter { !isIn(it.type) && it.acc == a.id }.sumOf { it.amount + it.fee }
            val r = s5.rows.size + 1
            tb += a.opening + inn - outt
            s5.row(s(a.label), n(a.opening), n(inn), n(outt), f("B$r+C$r-D$r", a.opening + inn - outt, NUM))
        }
        s5.row(s(total, TOT_TXT), blank(), blank(), blank(), f("SUM(E2:E${book.accounts.size + 1})", tb))

        // 6. company money
        val s6 = Sheet(L("Company", "الشركة"), listOf(13, 14, 26, 26, 16, 15))
        s6.row(s(L("Date", "التاريخ"), H_BLUE), s(L("Amount $cur", "المبلغ $cur"), H_BLUE), s(L("What", "البيان"), H_BLUE), s(L("Group", "التصنيف"), H_GREEN),
            s(L("Reimbursed", "تم الاسترداد"), H_ORANGE), s(L("Reimbursed on", "تاريخ الاسترداد"), H_ORANGE))
        val comp = list.filter { it.type == EXP && it.company }.sortedWith(compareBy<Tx> { it.reimbursed }.thenBy { it.ts })
        for (t in comp) s6.row(d(Math.floor(serial(t.ts)), DATE), n(t.amount + t.fee), s(book.title(t) + if (t.note.isNotEmpty() && t.party != 0L) " · " + t.note else ""), s(book.groupName(t.group)),
            s(if (t.reimbursed) yes else no), if (t.reimbursed && t.reimbTs > 0) d(Math.floor(serial(t.reimbTs)), DATE) else s(""))
        if (comp.isNotEmpty()) {
            val e = comp.size + 1
            s6.row(s(L("Total paid for the company", "مجموع المدفوع عن الشركة"), TOT_TXT), f("SUM(B2:B$e)", comp.sumOf { it.amount + it.fee }), blank(), blank(), blank(), blank())
            s6.row(s(L("Still to get back", "المتبقي للاسترداد"), TOT_TXT), f("SUMIF(E2:E$e,\"${esc(no)}\",B2:B$e)", comp.filter { !it.reimbursed }.sumOf { it.amount + it.fee }), blank(), blank(), blank(), blank())
        }

        // 7. debts with people: what is still owed, each way
        val s7 = Sheet(L("Debts", "الديون"), listOf(26, 18, 15, 18, 15))
        s7.row(s(L("Person", "الشخص"), H_BLUE), s(L("I owe $cur", "عليّ $cur"), H_ORANGE), s(L("Due on", "تاريخ الاستحقاق"), H_ORANGE), s(L("Owes me $cur", "لي $cur"), H_GREEN), s(L("Due on", "تاريخ الاستحقاق"), H_GREEN))
        for (x in book.debts) s7.row(s(book.party(x.party)?.name ?: "?"), n(x.iOwe), if (x.dueOwe > 0) d(Math.floor(serial(x.dueOwe)), DATE) else s(""), n(x.owesMe), if (x.dueOwed > 0) d(Math.floor(serial(x.dueOwed)), DATE) else s(""))

        val sheets = listOf(s1, s2, s3, s4, s5, s6, s7)
        val head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        ZipOutputStream(out).use { z ->
            fun put(name: String, body: String) { z.putNextEntry(ZipEntry(name)); z.write((head + body).toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
                "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
                sheets.indices.joinToString("") { "<Override PartName=\"/xl/worksheets/sheet${it + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" } + "</Types>")
            put("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")
            put("xl/workbook.xml", "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>" +
                sheets.mapIndexed { i, sh -> "<sheet name=\"${esc(sh.name)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>" }.joinToString("") + "</sheets><calcPr fullCalcOnLoad=\"1\"/></workbook>")
            put("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                sheets.indices.joinToString("") { "<Relationship Id=\"rId${it + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet${it + 1}.xml\"/>" } +
                "<Relationship Id=\"rId${sheets.size + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>")
            put("xl/styles.xml", styles())
            sheets.forEachIndexed { i, sh ->
                val rtl = if (Lang.ar) " rightToLeft=\"1\"" else ""
                put("xl/worksheets/sheet${i + 1}.xml", "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
                    "<sheetViews><sheetView workbookViewId=\"0\"$rtl><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>" +
                    "<sheetFormatPr defaultRowHeight=\"18\"/><cols>" + sh.widths.mapIndexed { c, w -> "<col min=\"${c + 1}\" max=\"${c + 1}\" width=\"$w\" customWidth=\"1\"/>" }.joinToString("") + "</cols>" +
                    "<sheetData>" + sh.rows.joinToString("") + "</sheetData>" +
                    (if (sh.filterCols > 0 && i == 0 && list.isNotEmpty()) "<autoFilter ref=\"A1:${col(sh.filterCols - 1)}${list.size + 1}\"/>" else "") + "</worksheet>")
            }
        }
    }

    private fun styles(): String {
        fun fill(rgb: String) = "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF$rgb\"/><bgColor indexed=\"64\"/></patternFill></fill>"
        val border = "<border><left style=\"thin\"><color rgb=\"FFB9C7C0\"/></left><right style=\"thin\"><color rgb=\"FFB9C7C0\"/></right><top style=\"thin\"><color rgb=\"FFB9C7C0\"/></top><bottom style=\"thin\"><color rgb=\"FFB9C7C0\"/></bottom><diagonal/></border>"
        fun xf(num: Int, font: Int, fill: Int, align: String = "") = "<xf numFmtId=\"$num\" fontId=\"$font\" fillId=\"$fill\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\"" +
            (if (align.isEmpty()) "/>" else " applyAlignment=\"1\"><alignment horizontal=\"$align\" vertical=\"center\" wrapText=\"1\"/></xf>")
        return "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<numFmts count=\"3\"><numFmt numFmtId=\"164\" formatCode=\"#,##0\"/><numFmt numFmtId=\"165\" formatCode=\"dd/mm/yyyy\"/><numFmt numFmtId=\"166\" formatCode=\"hh:mm\"/></numFmts>" +
            "<fonts count=\"3\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
            "<fills count=\"6\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" + fill("1F5FA8") + fill("0B7A4B") + fill("C2570C") + fill("E3F2E9") + "</fills>" +
            "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>$border</borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"10\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
            xf(0, 1, 2, "center") + xf(0, 1, 3, "center") + xf(0, 1, 4, "center") +
            xf(0, 0, 0) + xf(164, 0, 0) + xf(165, 0, 0) + xf(166, 0, 0) + xf(0, 2, 5) + xf(164, 2, 5) +
            "</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"
    }
}
