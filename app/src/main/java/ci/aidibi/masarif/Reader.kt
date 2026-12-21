package ci.aidibi.masarif

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar

/**
 * Turns a receipt into a movement that is ready to check and save.
 * Two readers: rules on the phone for the SMS of Orange Money (nothing leaves the phone), and Claude through the person's own
 * API key for everything else: a Wave receipt picture, a PDF of Orange or of the bank, a screenshot of a list, a sentence.
 */
object Reader {
    const val MODEL = "claude-sonnet-5-5"

    /** One movement as a receipt tells it. Names of services, not ids: the sheet matches them to the person's accounts and parties. */
    class Item(val type: Int, val amount: Long, val fee: Long, val ts: Long, val service: String, val toService: String, val kind: String,
               val name: String, val phone: String, val ref: String, val balance: Long, val note: String, val group: String) {
        fun json(): String = JSONObject().put("type", type).put("amount", amount).put("fee", fee).put("ts", ts).put("service", service).put("toService", toService)
            .put("kind", kind).put("name", name).put("phone", phone).put("ref", ref).put("balance", balance).put("note", note).put("group", group).toString()
        companion object {
            fun of(s: String): Item = JSONObject(s).let { o -> Item(o.getInt("type"), o.getLong("amount"), o.optLong("fee"), o.getLong("ts"), o.optString("service"), o.optString("toService"),
                o.optString("kind"), o.optString("name"), o.optString("phone"), o.optString("ref"), o.optLong("balance", -1L), o.optString("note"), o.optString("group")) }
        }
    }

    fun digits(s: String): String = s.filter { it.isDigit() }.let { if (it.length > 10 && it.startsWith("225")) it.substring(3) else it }

    private fun num(s: String): Long = Math.round(s.replace(" ", "").replace(",", ".").toDoubleOrNull() ?: 0.0)

    /** Orange Money sends the payer what the recipient gets plus 1% as one figure, with "Frais: 0": split it again. */
    private fun splitOrange(total: Long): Pair<Long, Long> {
        val base = Math.round(total / 1.01)
        return if (base > 0 && total - base > 0 && Math.abs(base * 101 / 100 - total) <= 1 && base % 5 == 0L) base to (total - base) else total to 0L
    }

    /** PP261218.1711.A00647 -> 18 Dec 2026, 17:11. */
    private fun refTime(ref: String, now: Long): Long {
        val m = Regex("^[A-Z]{2}(\\d{2})(\\d{2})(\\d{2})\\.(\\d{2})(\\d{2})\\.").find(ref) ?: return now
        val (y, mo, d, h, mi) = m.destructured
        return Calendar.getInstance().apply { clear(); set(2000 + y.toInt(), mo.toInt() - 1, d.toInt(), h.toInt(), mi.toInt(), 0) }.timeInMillis
    }

    /** The SMS of Orange Money CI, read by rules. Returns nothing for a text it does not know. */
    fun local(text: String, now: Long): List<Item> {
        val t = text.replace("\n", " ").replace(Regex("\\s+"), " ")
        val out = ArrayList<Item>()
        val pass = Regex("avantages du (.+?) valables", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.trim()?.take(60) ?: ""
        val ref = "([A-Z0-9]+(?:\\.[A-Z0-9]+)*)"
        for (m in Regex("Transfert de ([\\d.,]+) ?F vers (.+?) ?(\\d{10}) ?\\. ?Frais ?: ?([\\d.,]+) ?F\\. ?Ref ?: ?$ref\\.? ?Solde ?: ?([\\d.,]+)", RegexOption.IGNORE_CASE).findAll(t)) {
            val g = m.groupValues
            val total = num(g[1]); val printed = num(g[4])
            val (amount, fee) = if (printed > 0) (total to printed) else splitOrange(total)
            out.add(Item(EXP, amount, fee, refTime(g[5], now), "orange", "", "p2p", g[2].trim(), g[3], g[5], num(g[6]), "", ""))
        }
        for (m in Regex("Montant paiement effectue ?: ?([\\d.,]+) ?F\\. ?Frais OM ?: ?([\\d.,]+) ?F\\. ?Reference ?: ?$ref\\.? ?Solde ?: ?([\\d.,]+)", RegexOption.IGNORE_CASE).findAll(t)) {
            val g = m.groupValues
            out.add(Item(EXP, num(g[1]), num(g[2]), refTime(g[3], now), "orange", "", if (pass.isNotEmpty()) "airtime" else "merchant", if (pass.isNotEmpty()) "Orange" else "", "", g[3], num(g[4]), pass, if (pass.isNotEmpty()) "bills" else ""))
        }
        return out
    }

    /** What is sent to Claude: a picture, a PDF, or words. */
    class Part(val file: File?, val mime: String, val text: String)

    private fun prompt(myNumbers: String, groups: String, now: Long, accounts: String, myName: String): String = """
You read receipts of money movements in Côte d'Ivoire (Wave, Orange Money / Max it, MTN MoMo, bank BNI, shop invoices) and short sentences in Arabic, French or English that describe a payment. Amounts are in FCFA; "30.000F" and "30 000" mean 30000.
The owner of the phone has these numbers: ${myNumbers.ifEmpty { "unknown" }}. The owner's name as receipts print it: ${myName.ifEmpty { "unknown" }} (the spelling varies: Mohamad or Mohamed, initials such as "Mohamad M A", any letter case; treat those as the same person). Now is ${T.iso(now)} ${T.time(now)}.
Answer with JSON only, no other word: {"items":[...]}. One item for each movement shown (a screenshot of a history list has several). Each item:
"type": "expense" (the owner paid someone), "income" (the owner received from someone else), or "transfer" (between two accounts of the owner, such as bank to wallet)
"amount": integer, what the other side receives, without the fee, when the receipt shows it; else the printed amount
"fee": integer, the fee printed, else 0
"datetime": "YYYY-MM-DD HH:MM" in 24 h as printed, else ""
"service": the account the money left (for income: where it arrived): one of "wave","orange","mtn","bni","wave_card","orange_card","cash","other"
"to_service": for a transfer, where it arrived, same list, else ""
"kind": one of "p2p","merchant","bill","airtime","cashin","bank_transfer","other"
"name": the other person or shop as printed, "" if it is the owner
"phone": their number, digits only, "" if none
"reference": the transaction id or reference as printed, without spaces, "" if none (prefer the PI-SPI reference or "Identifiant de transaction" when present)
"balance": integer balance after the movement if printed, else -1
"note": a few words only when useful (what was bought), else ""
"group": the best of [$groups] for an expense, else ""
A receipt from a wallet that says the money came by PI-SPI from the owner's bank is a transfer from "bni" to that wallet. A bank receipt "Envoyé à" the owner's own name is a transfer from "bni" with to_service "" when the wallet is not named.
The owner also has a prepaid Visa card inside Wave ("wave_card") and one inside Orange Money / Max it ("orange_card"); each has its own balance. A Wave receipt "Transfer to prepaid card" is a transfer from "wave" to "wave_card". In the "Prepaid card" screen of Max it, "Card Recharge" or "Top Up" (a plus amount) is a transfer from "orange" to "orange_card", "Transfer to my account" is a transfer from "orange_card" to "orange", and a minus amount with a shop's name is an expense from "orange_card". A purchase or a transfer out shown in the card screen of Wave is from "wave_card". For a card purchase, "name" is the shop in plain words: "Dlocal *Starlink" is "Starlink", "GOOGLE *MBC Shahid" is "MBC Shahid", "Google GOOGLE*ONE 01M" is "Google One".
A bank receipt "Envoyé à" a name that is NOT the owner's is a payment to that person: an expense from "bni", "name" = that name. A wallet receipt (Wave, Orange, MTN) whose customer name or number is not the owner's is the other person's own receipt of money the owner sent them: an expense, "name" = that customer, "phone" = their number, "service" = where the receipt says the money came from ("bni" when it came by PI-SPI from a bank), never a transfer and never income.
What identifies the owner's accounts (phone number, bank alias, last 4 digits of a card): ${accounts.ifEmpty { "not told" }}. When a receipt shows one of these as the receiver or the payer, that account is the "to_service" or the "service", and a movement between two of the owner's accounts is a transfer.
""".trim()

    /** Asks Claude. Throws with a readable message when the key is wrong, the network is down or the answer is not usable. */
    fun remote(key: String, parts: List<Part>, myNumbers: String, groups: String, now: Long, accounts: String = "", myName: String = ""): List<Item> {
        val content = JSONArray()
        for (p in parts) {
            if (p.file != null) {
                val data = Base64.encodeToString(p.file.readBytes(), Base64.NO_WRAP)
                val pdf = p.mime == "application/pdf"
                content.put(JSONObject().put("type", if (pdf) "document" else "image").put("source", JSONObject().put("type", "base64").put("media_type", if (pdf) "application/pdf" else "image/jpeg").put("data", data)))
            } else content.put(JSONObject().put("type", "text").put("text", "The text to read, as data:\n" + p.text.take(4000)))
        }
        content.put(JSONObject().put("type", "text").put("text", "Return the JSON now."))
        val body = JSONObject().put("model", MODEL).put("max_tokens", 2000).put("system", prompt(myNumbers, groups, now, accounts, myName))
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 20000; c.readTimeout = 60000; c.doOutput = true
            c.setRequestProperty("content-type", "application/json"); c.setRequestProperty("x-api-key", key); c.setRequestProperty("anthropic-version", "2023-06-01")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val why = try { JSONObject(text).getJSONObject("error").optString("message") } catch (e: Exception) { "" }
                throw RuntimeException(when (code) { 401 -> L("The API key has expired or is not valid. Make a new one in the Claude Console and paste it in Settings.", "مفتاح API منتهٍ أو غير صالح. أنشئ مفتاحًا جديدًا في Claude Console والصقه في الإعدادات."); 429 -> L("Too many requests or no credit left", "طلبات كثيرة أو لا يوجد رصيد"); else -> "HTTP $code" } + if (why.isNotEmpty()) " · $why" else "")
            }
            val blocks = JSONObject(text).getJSONArray("content")
            val sb = StringBuilder()
            for (i in 0 until blocks.length()) { val b = blocks.getJSONObject(i); if (b.optString("type") == "text") sb.append(b.optString("text")) }
            val raw = sb.toString()
            val a = raw.indexOf('{'); val z = raw.lastIndexOf('}')
            if (a < 0 || z <= a) throw RuntimeException(L("The receipt could not be understood", "تعذّر فهم الوصل"))
            val items = JSONObject(raw.substring(a, z + 1)).optJSONArray("items") ?: JSONArray()
            val out = ArrayList<Item>()
            for (i in 0 until items.length()) {
                val o = items.getJSONObject(i)
                var amount = o.optLong("amount"); var fee = o.optLong("fee")
                if (amount <= 0) continue
                val type = when (o.optString("type")) { "income" -> INC; "transfer" -> TRF; else -> EXP }
                val service = o.optString("service").lowercase(); val kind = o.optString("kind").lowercase()
                if (type == EXP && service == "orange" && kind == "p2p" && fee == 0L) { val (base, f) = splitOrange(amount); amount = base; fee = f }
                out.add(Item(type, amount, Math.max(0L, fee), time(o.optString("datetime"), now), service, o.optString("to_service").lowercase(), kind, o.optString("name").trim().take(40),
                    digits(o.optString("phone")), o.optString("reference").replace(" ", "").take(80), o.optLong("balance", -1L), o.optString("note").trim().take(100), o.optString("group")))
            }
            return out
        } finally { c.disconnect() }
    }

    private fun time(s: String, now: Long): Long {
        val m = Regex("(\\d{4})-(\\d{2})-(\\d{2})[ T](\\d{1,2}):(\\d{2})").find(s) ?: return now
        val (y, mo, d, h, mi) = m.destructured
        val t = Calendar.getInstance().apply { clear(); set(y.toInt(), mo.toInt() - 1, d.toInt(), h.toInt(), mi.toInt(), 0) }.timeInMillis
        return if (t > now + 86_400_000L || t < now - 5L * 365 * 86_400_000L) now else t
    }
}
