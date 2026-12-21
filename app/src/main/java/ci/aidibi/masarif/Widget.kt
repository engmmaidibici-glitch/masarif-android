package ci.aidibi.masarif

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews

/** The home screen widget of the app: the month, today, company money, the latest payments, and + to type a new one. */
class Widget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) { ids.forEach { update(ctx, mgr, it) } }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, newOptions: Bundle) { update(ctx, mgr, id) }

    companion object {
        fun refresh(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx) ?: return
                mgr.getAppWidgetIds(ComponentName(ctx, Widget::class.java)).forEach { update(ctx, mgr, it) }
            } catch (e: Exception) { }
        }

        private fun update(ctx: Context, mgr: AppWidgetManager, id: Int) {
            Prefs.load(ctx)
            val now = System.currentTimeMillis()
            val book = Db.get(ctx).book()
            val s = Summary(book, now)
            val budget = Prefs.budget(ctx)
            val rv = RemoteViews(ctx.packageName, if (Lang.ar) R.layout.widget_rtl else R.layout.widget_ltr)
            val grounds = intArrayOf(R.drawable.widget_bg_0, R.drawable.widget_bg_1, R.drawable.widget_bg_2, R.drawable.widget_bg_3, R.drawable.widget_bg_4, R.drawable.widget_bg_5)
            rv.setInt(R.id.w_root, "setBackgroundResource", grounds[Prefs.theme(ctx)])

            rv.setTextViewText(R.id.w_title, L("My spending · ", "مصروفي · ") + T.monthName(s.ym))
            rv.setTextViewText(R.id.w_total, money(s.month) + " " + CUR)
            rv.setTextViewText(R.id.w_sub, L("Today ", "اليوم ") + moneyShort(s.today) + "  ·  " + L("Week ", "الأسبوع ") + moneyShort(s.week) +
                if (budget > 0) "  ·  " + (if (s.month > budget) L("over budget", "تجاوز الميزانية") else Math.round(s.month * 100.0 / budget).toString() + "%") else "")

            // What fits: the widget can be resized, so rows come and go with its height.
            val opts = mgr.getAppWidgetOptions(id)
            val portrait = ctx.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
            var h = opts.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            if (h <= 0) h = 110
            var room = h - 28 - 50 - 24
            val barOn = budget > 0 && room >= 14
            if (barOn) room -= 14
            val owedOn = s.owed > 0 && room >= 20
            if (owedOn) room -= 20
            val rows = (room / 25).coerceIn(0, 3)

            rv.setViewVisibility(R.id.w_bar, if (barOn) View.VISIBLE else View.GONE)
            if (barOn) rv.setProgressBar(R.id.w_bar, 100, Math.min(100L, s.month * 100 / budget).toInt(), false)
            rv.setViewVisibility(R.id.w_owed, if (owedOn) View.VISIBLE else View.GONE)
            rv.setTextViewText(R.id.w_owed, L("The company owes me ", "مستحقّ لي على الشركة ") + money(s.owed))

            // The latest payments. Income never shows here: the home screen is open to anyone who holds the phone.
            val latest = book.txs.filter { !isIn(it.type) && !isDebt(it.type) }
            val rowIds = intArrayOf(R.id.w_r1, R.id.w_r2, R.id.w_r3)
            val nameIds = intArrayOf(R.id.w_r1n, R.id.w_r2n, R.id.w_r3n)
            val amountIds = intArrayOf(R.id.w_r1a, R.id.w_r2a, R.id.w_r3a)
            for (i in 0 until 3) {
                val t = latest.getOrNull(i)
                val on = i < rows && t != null
                rv.setViewVisibility(rowIds[i], if (on) View.VISIBLE else View.GONE)
                if (on && t != null) {
                    rv.setTextViewText(nameIds[i], book.title(t) + if (t.company) " · " + L("Company", "الشركة") else "")
                    rv.setTextViewText(amountIds[i], money(t.amount))
                }
            }

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            rv.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags))
            rv.setOnClickPendingIntent(R.id.w_add, PendingIntent.getActivity(ctx, 2,
                Intent(ctx, AddActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK), flags))
            mgr.updateAppWidget(id, rv)
        }
    }
}
