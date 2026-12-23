package com.dnsguard.rules

import com.dnsguard.data.RuleItem
import com.dnsguard.data.RuleKind

/**
 * 规则解析：支持 AdGuard / ABP 常用 DNS 语法子集。
 *
 * 支持的写法：
 *   ||example.com^          拦截域名及其子域
 *   @@||example.com^        白名单（放行）
 *   example.com             拦截域名及其子域
 *   |http://example.com|    完整 URL（自动提取 host）
 *   0.0.0.0 example.com     hosts 格式
 *   /(^|\.)ads?\d+\.com/    正则
 *   *ads*                   通配符
 *   $important  $app=包名  $dnstype=A  $badfilter
 */
object RuleParser {

    private val HOSTS_IP = Regex("^(0\\.0\\.0\\.0|127\\.0\\.0\\.1|::1?|::)\\s+(.+)$")
    private val DOMAIN_RE = Regex("^[a-z0-9_]([a-z0-9_\\-]*[a-z0-9_])?(\\.[a-z0-9_]([a-z0-9_\\-]*[a-z0-9_])?)+$")

    /** 解析一行文本，无法识别或不需要的类型返回 null */
    fun parse(line: String, listId: Long = 0): RuleItem? {
        var s = line.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("!") || s.startsWith("#") || s.startsWith("[")) return null
        // 行内注释
        val comment = s.indexOf(" #")
        if (comment > 0) s = s.substring(0, comment).trim()

        // hosts 格式
        HOSTS_IP.matchEntire(s)?.let { m ->
            val hosts = m.groupValues[2].trim().split(Regex("\\s+"))
            // 一行只取第一个域名，其余由调用方拆行
            val h = hosts.firstOrNull()?.lowercase() ?: return null
            if (h == "localhost" || h == "localhost.localdomain") return null
            return RuleItem(raw = line.trim(), pattern = h, kind = RuleKind.SUFFIX, whitelist = false, important = false, listId = listId)
        }

        var whitelist = false
        if (s.startsWith("@@")) {
            whitelist = true
            s = s.substring(2)
        }

        // 正则必须最先判断：规则体内部可能含 $ 和 | 等字符
        if (s.startsWith("/") && s.length > 2) {
            val lastSlash = s.lastIndexOf('/')
            if (lastSlash <= 0) return null
            val body = s.substring(1, lastSlash)
            val tail = s.substring(lastSlash + 1)
            var reImportant = false
            var reApps: List<String>? = null
            if (tail.startsWith("$")) {
                for (m in tail.substring(1).split(',')) {
                    val mm = m.trim().lowercase()
                    when {
                        mm == "important" -> reImportant = true
                        mm == "badfilter" -> return null
                        mm.startsWith("app=") -> reApps = mm.removePrefix("app=").split('|').filter { it.isNotBlank() }
                    }
                }
            } else if (tail.isNotEmpty()) {
                return null
            }
            if (!isValidRegex(body)) return null
            return RuleItem(
                raw = line.trim(), pattern = body, kind = RuleKind.REGEX,
                whitelist = whitelist, important = reImportant, apps = reApps, listId = listId
            )
        }

        // 修饰符
        var important = false
        var apps: List<String>? = null
        val dollar = s.lastIndexOf('$')
        if (dollar > 0) {
            val mods = s.substring(dollar + 1).split(',')
            for (m in mods) {
                val mm = m.trim().lowercase()
                when {
                    mm == "important" -> important = true
                    mm == "badfilter" -> return null
                    mm.startsWith("app=") -> apps = mm.removePrefix("app=").split('|').filter { it.isNotBlank() }
                    mm.startsWith("dnstype=") || mm.startsWith("client=") || mm.startsWith("ctag=") -> {}
                    mm.startsWith("denyallow=") || mm.startsWith("dnsrewrite") -> {}
                    mm == "third-party" || mm == "3p" || mm == "first-party" || mm == "1p" -> {}
                    else -> {}
                }
            }
            s = s.substring(0, dollar).trim()
        }
        if (s.isEmpty()) return null

        // 完整 URL
        if (s.contains("://")) {
            val host = runCatching { java.net.URI(if (s.startsWith("|")) s.substring(1).trimStart('|') else s).host }.getOrNull()
                ?: return null
            if (!host.contains('.')) return null
            return RuleItem(raw = line.trim(), pattern = host.lowercase(), kind = RuleKind.SUFFIX, whitelist = whitelist, important = important, apps = apps, listId = listId)
        }

        // 锚定到域名开头 ||
        if (s.startsWith("||")) {
            var d = s.removePrefix("||")
            d = d.trimEnd('^', '|')
            d = d.substringBefore('/')
            d = d.trimStart('.', '*')
            if (!isDomainLike(d)) return null
            return RuleItem(raw = line.trim(), pattern = d.lowercase(), kind = RuleKind.SUFFIX, whitelist = whitelist, important = important, apps = apps, listId = listId)
        }

        // 精确锚定 |domain|
        if (s.startsWith("|")) {
            val d = s.trim('|')
            if (!isDomainLike(d)) return null
            return RuleItem(raw = line.trim(), pattern = d.lowercase(), kind = RuleKind.SUFFIX, whitelist = whitelist, important = important, apps = apps, listId = listId)
        }

        // 通配符
        if (s.contains('*')) {
            val re = wildcardToRegex(s)
            if (re == null) return null
            return RuleItem(raw = line.trim(), pattern = re, kind = RuleKind.WILDCARD, whitelist = whitelist, important = important, apps = apps, listId = listId)
        }

        // 纯域名
        var d = s.trimEnd('^').trimStart('.')
        if (d.contains('/')) d = d.substringBefore('/')
        if (!isDomainLike(d)) return null
        return RuleItem(raw = line.trim(), pattern = d.lowercase(), kind = RuleKind.SUFFIX, whitelist = whitelist, important = important, apps = apps, listId = listId)
    }

    /** 规范化：去掉 www. 之类无意义前缀？不做，保持原样 */
    private fun isDomainLike(d: String): Boolean {
        if (d.length < 3 || d.length > 253) return false
        if (!d.contains('.')) return false
        val lower = d.lowercase()
        if (lower.contains("localhost")) return false
        return DOMAIN_RE.matches(lower) || lower.startsWith("*.")
    }

    private fun wildcardToRegex(w: String): String? {
        val sb = StringBuilder()
        for (c in w) {
            when (c) {
                '*' -> sb.append(".*")
                '^' -> sb.append("(?:[./:]|$)")
                '|' -> if (sb.isEmpty()) sb.append("^")
                '.' -> sb.append("\\.")
                '?' -> sb.append('.')
                else -> if (c.isLetterOrDigit() || c == '-' || c == '_') sb.append(c)
                    else sb.append(Regex.escape(c.toString()))            }
        }
        val body = sb.toString()
        return if (isValidRegex(body)) "^$body\$" else null
    }

    private fun isValidRegex(s: String): Boolean = try {
        Regex(s); true
    } catch (e: Exception) {
        false
    }

    private fun typeOf(s: String): Int = when (s.uppercase()) {
        "A" -> 1; "AAAA" -> 28; "CNAME" -> 5; "TXT" -> 16; "HTTPS" -> 65; else -> -1
    }
}
