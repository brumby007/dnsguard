package com.dnsguard.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.dnsguard.data.Db
import com.dnsguard.data.DomainRow
import com.dnsguard.data.LogEntry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 记录导出。两种格式：
 *  - 域名清单：按域名聚合，带"被拦截次数"，被拦截为 0 的就是没命中规则的可疑域名
 *  - 完整记录：每一条查询一行，含时间、类型、命中规则、耗时
 */
object Exporter {

    enum class Range(val label: String) { TODAY("今天"), WEEK("近 7 天"), ALL("全部") }
    enum class Format(val label: String) { DOMAINS("域名清单"), CSV("完整记录") }

    class Result(
        val text: String,
        val fileName: String,
        val mime: String,
        val summary: String,
        val empty: Boolean = false
    )

    private val mdhm = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    private val full = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    private val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault())

    fun sinceOf(range: Range): Long = when (range) {
        Range.TODAY -> Util.todayStart()
        Range.WEEK -> System.currentTimeMillis() - 7 * 86_400_000L
        Range.ALL -> 0L
    }

    fun build(range: Range, format: Format): Result {
        val since = sinceOf(range)
        val now = System.currentTimeMillis()
        val stampStr = stamp.format(Date(now))
        return when (format) {
            Format.DOMAINS -> buildDomains(range, since, now, stampStr)
            Format.CSV -> buildCsv(range, since, now, stampStr)
        }
    }

    private fun buildDomains(range: Range, since: Long, now: Long, stampStr: String): Result {
        val rows = Db.exportDomains(since)
        val totalQuery = rows.sumOf { it.total }
        val blockedDomains = rows.count { it.blocked > 0 }
        val sb = StringBuilder(rows.size * 64 + 512)

        sb.append("# DNS卫士 · 域名访问记录导出\n")
        sb.append("# 生成时间: ").append(full.format(Date(now))).append('\n')
        sb.append("# 统计范围: ").append(range.label)
        if (since > 0) sb.append("（自 ").append(mdhm.format(Date(since))).append("）")
        sb.append('\n')
        sb.append("# 查询次数: ").append(totalQuery)
            .append("   独立域名: ").append(rows.size)
            .append("   被拦截域名: ").append(blockedDomains)
            .append('\n')
        sb.append("# 说明: 「被拦截次数」为 0 表示当前规则未命中该校域名，可能就是漏拦的广告/遥测\n")
        sb.append("# 列: 域名<TAB>请求次数<TAB>被拦截次数<TAB>最近访问\n")
        sb.append("# ----\n")
        for (r in rows) {
            sb.append(r.domain).append('\t')
                .append(r.total).append('\t')
                .append(r.blocked).append('\t')
                .append(mdhm.format(Date(r.lastTs))).append('\n')
        }
        if (rows.isEmpty()) sb.append("# （该范围内没有记录）\n")

        return Result(
            text = sb.toString(),
            fileName = "dnsguard_domains_$stampStr.txt",
            mime = "text/plain",
            summary = "${rows.size} 个域名 / $totalQuery 次查询",
            empty = rows.isEmpty()
        )
    }

    private fun buildCsv(range: Range, since: Long, now: Long, stampStr: String): Result {
        val rows = Db.exportRows(since)
        val blocked = rows.count { it.blocked }
        val sb = StringBuilder(rows.size * 80 + 256)

        sb.append("# DNS卫士 · 完整查询记录 ")
            .append(full.format(Date(now)))
            .append(" · 范围 ").append(range.label)
            .append(" · 共 ").append(rows.size).append(" 条，拦截 ").append(blocked).append(" 条\n")
        sb.append("时间,域名,类型,结果,命中规则,耗时ms\n")
        for (e in rows) {
            sb.append(full.format(Date(e.ts))).append(',')
                .append(e.domain).append(',')
                .append(Util.typeName(e.qtype)).append(',')
                .append(if (e.blocked) "拦截" else "放行").append(',')
                .append(csvCell(e.rule ?: "")).append(',')
                .append(e.ms).append('\n')
        }

        return Result(
            text = sb.toString(),
            fileName = "dnsguard_records_$stampStr.csv",
            mime = "text/csv",
            summary = "${rows.size} 条记录（拦截 $blocked）",
            empty = rows.isEmpty()
        )
    }

    private fun csvCell(v: String): String {
        if (v.isEmpty()) return ""
        return if (v.any { it == ',' || it == '"' || it == '\n' }) {
            "\"" + v.replace("\"", "\"\"") + "\""
        } else v
    }

    fun copy(ctx: Context, text: String): Boolean {
        return runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("DNS卫士记录", text))
            true
        }.getOrDefault(false)
    }

    /** 写入缓存目录并唤起系统分享面板 */
    fun share(ctx: Context, r: Result) {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, r.fileName)
        file.writeText(r.text, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = r.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "DNS卫士记录导出")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, "导出记录"))
    }

    /** 清理历史导出文件 */
    fun cleanup(ctx: Context) {
        runCatching {
            File(ctx.cacheDir, "exports").listFiles()
                ?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }
                ?.forEach { it.delete() }
        }
    }
}
