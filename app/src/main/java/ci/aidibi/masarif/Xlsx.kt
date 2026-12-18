package ci.aidibi.masarif

import java.io.OutputStream
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a real .xlsx with no library: 4 sheets (all expenses, by month, by category, company money).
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

    fun write(all: List<Expense>, now: Long, out: OutputStream) {
        val list = all.sortedBy { it.ts }
        val yes = L("Yes", "إي"); val no = L("Not yet", "بعد")
        val personal = L("Personal", "شخصي"); val company = L("Company", "شركة")
        val total = L("Total", "المجموع")

        // 1. every expense
        val s1 = Sheet(L("Expenses", "المصاريف"), listOf(13, 8, 14, 34, 20, 12, 14, 15))
        s1.row(s(L("Date", "التاريخ"), H_BLUE), s(L("Time", "الوقت"), H_BLUE), s(L("Amount ($CUR)", "المبلغ ($CUR)"), H_BLUE), s(L("What", "شو"), H_BLUE),
            s(L("Category", "التصنيف"), H_GREEN), s(L("Type", "النوع"), H_GREEN),
            s(L("Reimbursed", "انقبض"), H_ORANGE), s(L("Reimbursed on", "تاريخ القبض"), H_ORANGE))
        for (e in list) {
            val day = Math.floor(serial(e.ts))
            s1.row(d(day, DATE), d(serial(e.ts) - day, TIME), n(e.amount), s(e.note), s(Cats.get(e.cat).label), s(if (e.company) company else personal),
                if (e.company) s(if (e.reimbursed) yes else no) else s(""),
                if (e.company && e.reimbursed && e.reimbTs > 0) d(Math.floor(serial(e.reimbTs)), DATE) else s(""))
        }
        s1.filterCols = 8
        val last1 = list.size + 1
        if (list.isNotEmpty()) s1.row(s(total, TOT_TXT), blank(), f("SUBTOTAL(109,C2:C$last1)", list.sumOf { it.amount }), blank(), blank(), blank(), blank(), blank())

        // 2. by month
        val s2 = Sheet(L("By month", "حسب الشهر"), listOf(22, 16, 16, 18, 16, 12))
        s2.row(s(L("Month", "الشهر"), H_BLUE), s(personal, H_GREEN), s(company, H_ORANGE), s(L("Company not paid back", "شركة - بعد ما انقبض"), H_ORANGE), s(total, H_BLUE), s(L("Payments", "عدد الدفعات"), H_BLUE))
        val months = list.groupBy { T.ym(it.ts) }.toSortedMap()
        for ((ym, es) in months) {
            val p = es.filter { !it.company }.sumOf { it.amount }; val c = es.filter { it.company }.sumOf { it.amount }
            s2.row(s(T.monthYear(ym)), n(p), n(c), n(es.filter { it.company && !it.reimbursed }.sumOf { it.amount }), n(p + c), n(es.size.toLong()))
        }
        if (months.isNotEmpty()) {
            val e = months.size + 1
            s2.row(s(total, TOT_TXT), f("SUM(B2:B$e)", list.filter { !it.company }.sumOf { it.amount }), f("SUM(C2:C$e)", list.filter { it.company }.sumOf { it.amount }),
                f("SUM(D2:D$e)", list.filter { it.company && !it.reimbursed }.sumOf { it.amount }), f("SUM(E2:E$e)", list.sumOf { it.amount }), f("SUM(F2:F$e)", list.size.toLong()))
        }

        // 3. by category (personal money only), this month and all time
        val nowYm = T.ym(now)
        val s3 = Sheet(L("By category", "حسب التصنيف"), listOf(24, 20, 18, 12))
        s3.row(s(L("Category", "التصنيف"), H_GREEN), s(T.monthYear(nowYm), H_BLUE), s(L("All time", "كل الفترة"), H_BLUE), s(L("Payments", "عدد الدفعات"), H_BLUE))
        val pers = list.filter { !it.company }
        val cats = Cats.all.map { c -> Triple(c, pers.filter { it.cat == c.key && T.ym(it.ts) == nowYm }.sumOf { it.amount }, pers.filter { it.cat == c.key }) }
            .filter { it.third.isNotEmpty() }.sortedByDescending { t -> t.third.sumOf { it.amount } }
        for ((c, m, es) in cats) s3.row(s(c.emoji + " " + c.label), n(m), n(es.sumOf { it.amount }), n(es.size.toLong()))
        if (cats.isNotEmpty()) {
            val e = cats.size + 1
            s3.row(s(total, TOT_TXT), f("SUM(B2:B$e)", cats.sumOf { it.second }), f("SUM(C2:C$e)", pers.sumOf { it.amount }), f("SUM(D2:D$e)", pers.size.toLong()))
        }

        // 4. company money
        val s4 = Sheet(L("Company", "الشركة"), listOf(13, 14, 34, 20, 14, 15))
        s4.row(s(L("Date", "التاريخ"), H_BLUE), s(L("Amount ($CUR)", "المبلغ ($CUR)"), H_BLUE), s(L("What", "شو"), H_BLUE), s(L("Category", "التصنيف"), H_GREEN),
            s(L("Reimbursed", "انقبض"), H_ORANGE), s(L("Reimbursed on", "تاريخ القبض"), H_ORANGE))
        val comp = list.filter { it.company }.sortedWith(compareBy<Expense> { it.reimbursed }.thenBy { it.ts })
        for (e in comp) s4.row(d(Math.floor(serial(e.ts)), DATE), n(e.amount), s(e.note), s(Cats.get(e.cat).label), s(if (e.reimbursed) yes else no),
            if (e.reimbursed && e.reimbTs > 0) d(Math.floor(serial(e.reimbTs)), DATE) else s(""))
        s4.filterCols = 6
        if (comp.isNotEmpty()) {
            val e = comp.size + 1
            s4.row(s(L("Total spent for the company", "مجموع مدفوعات الشركة"), TOT_TXT), f("SUM(B2:B$e)", comp.sumOf { it.amount }), blank(), blank(), blank(), blank())
            s4.row(s(L("Still to get back", "بعد بدي إقبض"), TOT_TXT), f("SUMIF(E2:E$e,\"${esc(no)}\",B2:B$e)", comp.filter { !it.reimbursed }.sumOf { it.amount }), blank(), blank(), blank(), blank())
        }

        val sheets = listOf(s1, s2, s3, s4)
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
