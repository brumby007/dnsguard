package com.dnsguard.rules

import com.dnsguard.data.Db
import com.dnsguard.data.RuleItem
import com.dnsguard.data.RuleKind
import java.util.concurrent.ConcurrentHashMap

/**
 * 规则匹配引擎。规则量大时全靠哈希后缀查找，单次查询 O(标签数)，
 * 只有正则/通配规则才线性扫描（这类规则通常很少）。
 */
object RuleEngine {

    class Match(val blocked: Boolean, val rule: String, val listId: Long)

    private class Compiled(val rule: RuleItem, val regex: Regex?)

    @Volatile private var blockSuffix = HashMap<String, RuleItem>()
    @Volatile private var blockSuffixImp = HashMap<String, RuleItem>()
    @Volatile private var allowSuffix = HashMap<String, RuleItem>()
    @Volatile private var allowSuffixImp = HashMap<String, RuleItem>()
    @Volatile private var othersBlock = emptyList<Compiled>()
    @Volatile private var othersAllow = emptyList<Compiled>()

    @Volatile var totalRules = 0
        private set
    @Volatile var loaded = false
        private set

    /** 命中计数缓冲，由 DnsVpnService 定期落库 */
    val hitBuffer = ConcurrentHashMap<String, Long>()

    fun reload() {
        val rules = Db.allRules(enabledOnly = true)
        val bs = HashMap<String, RuleItem>(rules.size)
        val bsi = HashMap<String, RuleItem>()
        val asu = HashMap<String, RuleItem>()
        val asi = HashMap<String, RuleItem>()
        val ob = ArrayList<Compiled>()
        val oa = ArrayList<Compiled>()

        for (r in rules) {
            when (r.kind) {
                RuleKind.SUFFIX -> {
                    when {
                        r.whitelist && r.important -> asi[r.pattern] = r
                        r.whitelist -> asu[r.pattern] = r
                        r.important -> bsi[r.pattern] = r
                        else -> bs[r.pattern] = r
                    }
                }
                RuleKind.REGEX, RuleKind.WILDCARD -> {
                    val re = runCatching { Regex(r.pattern, RegexOption.IGNORE_CASE) }.getOrNull() ?: continue
                    val c = Compiled(r, re)
                    if (r.whitelist) oa.add(c) else ob.add(c)
                }
            }
        }

        blockSuffix = bs
        blockSuffixImp = bsi
        allowSuffix = asu
        allowSuffixImp = asi
        othersBlock = ob
        othersAllow = oa
        totalRules = rules.size
        loaded = true
    }

    /**
     * @return null 表示不拦截
     */
    fun match(domain: String, qtype: Int, pkg: String?, uid: Int): Match? {
        if (domain.isEmpty()) return null
        val d = if (domain.endsWith(".")) domain.dropLast(1) else domain

        // 1. $important 拦截最高优先
        findSuffix(blockSuffixImp, d, pkg)?.let { return hit(it, true) }
        for (c in othersBlock) {
            if (c.rule.important && c.regex!!.containsMatchIn(d) && appOk(c.rule, pkg)) return hit(c.rule, true)
        }

        // 2. 白名单
        findSuffix(allowSuffix, d, pkg)?.let { return null }
        findSuffix(allowSuffixImp, d, pkg)?.let { return null }
        for (c in othersAllow) {
            if (c.regex!!.containsMatchIn(d) && appOk(c.rule, pkg)) return null
        }

        // 3. 普通拦截
        findSuffix(blockSuffix, d, pkg)?.let { return hit(it, true) }
        for (c in othersBlock) {
            if (c.regex!!.containsMatchIn(d) && appOk(c.rule, pkg)) return hit(c.rule, true)
        }
        return null
    }

    private fun hit(r: RuleItem, blocked: Boolean): Match {
        hitBuffer.merge(r.raw, 1L) { a, b -> a + b }
        return Match(blocked, r.raw, r.listId)
    }

    /** 从完整域名开始逐个去掉左侧标签查表 */
    private fun findSuffix(map: Map<String, RuleItem>, domain: String, pkg: String?): RuleItem? {
        if (map.isEmpty()) return null
        var i = 0
        val len = domain.length
        while (i < len) {
            val r = map[domain.substring(i)]
            if (r != null && appOk(r, pkg)) return r
            val dot = domain.indexOf('.', i)
            if (dot < 0) break
            i = dot + 1
        }
        return null
    }

    /** $app= 限定；拿不到包名时按生效处理，避免规则静默失效 */
    private fun appOk(r: RuleItem, pkg: String?): Boolean {
        val apps = r.apps ?: return true
        if (apps.isEmpty()) return true
        if (pkg == null) return true
        return apps.any { it == pkg }
    }

    fun flushHits() {
        if (hitBuffer.isEmpty()) return
        val copy = HashMap(hitBuffer)
        hitBuffer.clear()
        runCatching { Db.applyHits(copy) }
    }
}
