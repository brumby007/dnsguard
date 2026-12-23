package com.dnsguard.data

/** DNS 查询记录 */
data class LogEntry(
    val ts: Long,
    val domain: String,
    val qtype: Int,
    val blocked: Boolean,
    val rule: String? = null,
    val uid: Int = -1,
    val pkg: String? = null,
    val ms: Int = 0
)

enum class RuleKind { SUFFIX, REGEX, WILDCARD }

/** 单条拦截规则 */
data class RuleItem(
    val id: Long = 0,
    val raw: String,
    val pattern: String,
    val kind: RuleKind,
    val whitelist: Boolean,
    val important: Boolean,
    val enabled: Boolean = true,
    val apps: List<String>? = null,
    val listId: Long = 0,
    val hits: Long = 0
)

/** 规则订阅源 */
data class SubItem(
    val id: Long = 0,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val lastUpdate: Long = 0,
    val count: Int = 0,
    val builtin: Boolean = false
)

/** 单日统计 */
data class DayStat(val day: String, val total: Int, val blocked: Int)

/** 域名聚合 */
data class DomainStat(val domain: String, val total: Int, val blocked: Int)

data class NamedStat(val name: String, val count: Int)

/** 导出用：域名聚合行 */
data class DomainRow(
    val domain: String,
    val total: Int,
    val blocked: Int,
    val lastTs: Long
)
