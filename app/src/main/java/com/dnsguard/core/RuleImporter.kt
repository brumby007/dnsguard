package com.dnsguard.core

import android.content.Context
import com.dnsguard.data.Db
import com.dnsguard.data.RuleItem
import com.dnsguard.rules.RuleParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 规则导入：文本 → 规则对象 → 落库。
 */
object RuleImporter {

    private val HOSTS_LINE = Regex("^(0\\.0\\.0\\.0|127\\.0\\.0\\.1|::1?|::)\\s+(.+)$")

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** 解析多行规则文本（自动处理 hosts 一行多域名的情况） */
    fun parseLines(text: String, listId: Long): List<RuleItem> {
        val out = ArrayList<RuleItem>(1024)
        val seen = HashSet<String>(2048)
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("!") || t.startsWith("#") || t.startsWith("[")) continue
            if (t.startsWith("//")) continue
            val hosts = HOSTS_LINE.find(t)
            if (hosts != null) {
                for (h in hosts.groupValues[2].trim().split(Regex("\\s+"))) {
                    if (h.isEmpty()) continue
                    val r = RuleParser.parse("0.0.0.0 $h", listId) ?: continue
                    if (seen.add(r.raw)) out.add(r)
                }
                continue
            }
            val r = RuleParser.parse(t, listId) ?: continue
            if (seen.add(r.raw)) out.add(r)
        }
        return out
    }

    /** 导入一段规则文本，返回新增条数 */
    fun importText(text: String, listId: Long = 0): Int {
        val rules = parseLines(text, listId)
        if (rules.isEmpty()) return 0
        return Db.insertRules(rules)
    }

    /** 首次启动导入内置规则 */
    fun ensureBuiltin(ctx: Context) {
        runCatching {
            val subs = Db.allSubs()
            if (subs.any { it.builtin }) return
            val id = Db.addSub("内置基础规则", "builtin://base", builtin = true)
            if (id <= 0L) return
            val text = ctx.assets.open("builtin_rules.txt").bufferedReader().use { it.readText() }
            val rules = parseLines(text, id)
            Db.insertRules(rules)
            Db.updateSub(id, rules.size, System.currentTimeMillis())
        }
    }

    fun fetch(url: String): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) DnsGuard/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    android.util.Log.w("DnsGuard", "fetch $url HTTP ${resp.code}")
                    null
                } else {
                    val body = resp.body?.string()
                    android.util.Log.i("DnsGuard", "fetch OK $url len=${body?.length}")
                    body
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("DnsGuard", "fetch fail $url: ${e.javaClass.simpleName} ${e.message}")
            null
        }
    }
}
