package com.dnsguard.core

import com.dnsguard.dns.DnsCodec
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Util {

    private val hms = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val mdhm = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    fun timeOfDay(ts: Long): String = hms.format(Date(ts))
    fun dateTime(ts: Long): String = mdhm.format(Date(ts))

    /** 今天零点 */
    fun todayStart(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun typeName(t: Int) = DnsCodec.typeName(t)

    fun pct(part: Int, total: Int): String {
        if (total <= 0) return "0%"
        val v = part * 100.0 / total
        return if (v >= 10) "${v.toInt()}%" else String.format(Locale.US, "%.1f%%", v)
    }

    fun ago(ts: Long): String {
        val d = System.currentTimeMillis() - ts
        return when {
            d < 60_000 -> "刚刚"
            d < 3_600_000 -> "${d / 60_000} 分钟前"
            d < 86_400_000 -> "${d / 3_600_000} 小时前"
            else -> "${d / 86_400_000} 天前"
        }
    }

    fun shortCount(n: Int): String = when {
        n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000f)
        n >= 10_000 -> String.format(Locale.US, "%.1fk", n / 1000f)
        else -> n.toString()
    }
}
