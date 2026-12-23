package com.dnsguard.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.dnsguard.core.App

class DbHelper(context: Context) : SQLiteOpenHelper(context, "dnsguard.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE dns_log(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                domain TEXT NOT NULL,
                qtype INTEGER NOT NULL DEFAULT 1,
                blocked INTEGER NOT NULL DEFAULT 0,
                rule TEXT,
                uid INTEGER NOT NULL DEFAULT -1,
                pkg TEXT,
                ms INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL("CREATE INDEX idx_log_ts ON dns_log(ts)")
        db.execSQL("CREATE INDEX idx_log_domain ON dns_log(domain)")

        db.execSQL(
            """CREATE TABLE rule(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                raw TEXT NOT NULL UNIQUE,
                pattern TEXT NOT NULL,
                kind TEXT NOT NULL,
                whitelist INTEGER NOT NULL DEFAULT 0,
                important INTEGER NOT NULL DEFAULT 0,
                enabled INTEGER NOT NULL DEFAULT 1,
                apps TEXT,
                list_id INTEGER NOT NULL DEFAULT 0,
                hits INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL("CREATE INDEX idx_rule_list ON rule(list_id)")

        db.execSQL(
            """CREATE TABLE subscription(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                url TEXT NOT NULL UNIQUE,
                enabled INTEGER NOT NULL DEFAULT 1,
                last_update INTEGER NOT NULL DEFAULT 0,
                count INTEGER NOT NULL DEFAULT 0,
                builtin INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 首版无升级路径
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }
}

object Db {

    private val helper: DbHelper by lazy { DbHelper(App.ctx) }
    val read: SQLiteDatabase get() = helper.readableDatabase
    val write: SQLiteDatabase get() = helper.writableDatabase

    // ---------------- 记录 ----------------

    fun insertLogs(list: List<LogEntry>) {
        if (list.isEmpty()) return
        val db = write
        db.beginTransaction()
        try {
            val cv = ContentValues()
            for (e in list) {
                cv.clear()
                cv.put("ts", e.ts)
                cv.put("domain", e.domain)
                cv.put("qtype", e.qtype)
                cv.put("blocked", if (e.blocked) 1 else 0)
                cv.put("rule", e.rule)
                cv.put("uid", e.uid)
                cv.put("pkg", e.pkg)
                cv.put("ms", e.ms)
                db.insert("dns_log", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * @param filter 0=全部 1=已拦截 2=已放行
     */
    fun queryLogs(limit: Int, offset: Int, filter: Int, keyword: String?): List<LogEntry> {
        val where = StringBuilder()
        val args = ArrayList<String>()
        when (filter) {
            1 -> where.append("blocked=1")
            2 -> where.append("blocked=0")
        }
        if (!keyword.isNullOrBlank()) {
            if (where.isNotEmpty()) where.append(" AND ")
            where.append("domain LIKE ?")
            args.add("%$keyword%")
        }
        val sql = "SELECT id,ts,domain,qtype,blocked,rule,uid,pkg,ms FROM dns_log" +
                (if (where.isNotEmpty()) " WHERE $where" else "") +
                " ORDER BY ts DESC LIMIT $limit OFFSET $offset"
        val out = ArrayList<LogEntry>(limit)
        read.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LogEntry(
                        ts = c.getLong(1),
                        domain = c.getString(2),
                        qtype = c.getInt(3),
                        blocked = c.getInt(4) == 1,
                        rule = if (c.isNull(5)) null else c.getString(5),
                        uid = c.getInt(6),
                        pkg = if (c.isNull(7)) null else c.getString(7),
                        ms = c.getInt(8)
                    )
                )
            }
        }
        return out
    }

    /** 返回 Pair(总数, 拦截数) */
    fun counts(since: Long): Pair<Int, Int> {
        read.rawQuery(
            "SELECT COUNT(*), SUM(blocked) FROM dns_log WHERE ts>=?",
            arrayOf(since.toString())
        ).use { c ->
            if (c.moveToFirst()) return c.getInt(0) to c.getInt(1)
        }
        return 0 to 0
    }

    fun topDomains(since: Long, limit: Int, blockedOnly: Boolean = false): List<DomainStat> {
        val extra = if (blockedOnly) " AND blocked=1" else ""
        val out = ArrayList<DomainStat>()
        read.rawQuery(
            "SELECT domain, COUNT(*), SUM(blocked) FROM dns_log WHERE ts>=$since$extra " +
                    "GROUP BY domain ORDER BY COUNT(*) DESC LIMIT $limit",
            null
        ).use { c ->
            while (c.moveToNext()) out.add(DomainStat(c.getString(0), c.getInt(1), c.getInt(2)))
        }
        return out
    }

    /** 导出用：原始明细行（倒序） */
    fun exportRows(since: Long, limit: Int = 50000): List<LogEntry> {
        val out = ArrayList<LogEntry>(1024)
        read.rawQuery(
            "SELECT ts,domain,qtype,blocked,rule,ms FROM dns_log WHERE ts>=? " +
                    "ORDER BY ts DESC LIMIT $limit",
            arrayOf(since.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LogEntry(
                        ts = c.getLong(0),
                        domain = c.getString(1),
                        qtype = c.getInt(2),
                        blocked = c.getInt(3) == 1,
                        rule = if (c.isNull(4)) null else c.getString(4),
                        ms = c.getInt(5)
                    )
                )
            }
        }
        return out
    }

    /** 导出用：按域名聚合（含放行数，便于找漏网之鱼） */
    fun exportDomains(since: Long, limit: Int = 30000): List<DomainRow> {
        val out = ArrayList<DomainRow>(1024)
        read.rawQuery(
            "SELECT domain, COUNT(*), SUM(blocked), MAX(ts) FROM dns_log WHERE ts>=? " +
                    "GROUP BY domain ORDER BY COUNT(*) DESC LIMIT $limit",
            arrayOf(since.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(DomainRow(c.getString(0), c.getInt(1), c.getInt(2), c.getLong(3)))
            }
        }
        return out
    }

    fun countSince(since: Long): Int {
        read.rawQuery("SELECT COUNT(*) FROM dns_log WHERE ts>=?", arrayOf(since.toString())).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    fun topRules(since: Long, limit: Int): List<NamedStat> {
        val out = ArrayList<NamedStat>()
        read.rawQuery(
            "SELECT rule, COUNT(*) FROM dns_log WHERE ts>=$since AND blocked=1 AND rule IS NOT NULL " +
                    "GROUP BY rule ORDER BY COUNT(*) DESC LIMIT $limit",
            null
        ).use { c ->
            while (c.moveToNext()) out.add(NamedStat(c.getString(0), c.getInt(1)))
        }
        return out
    }

    fun topApps(since: Long, limit: Int): List<NamedStat> {
        val out = ArrayList<NamedStat>()
        read.rawQuery(
            "SELECT pkg, COUNT(*) FROM dns_log WHERE ts>=$since AND pkg IS NOT NULL " +
                    "GROUP BY pkg ORDER BY COUNT(*) DESC LIMIT $limit",
            null
        ).use { c ->
            while (c.moveToNext()) out.add(NamedStat(c.getString(0), c.getInt(1)))
        }
        return out
    }

    fun daily(days: Int): List<DayStat> {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val map = LinkedHashMap<String, IntArray>()
        read.rawQuery(
            "SELECT strftime('%m-%d', ts/1000, 'unixepoch', 'localtime') d, COUNT(*), SUM(blocked) " +
                    "FROM dns_log WHERE ts>=$since GROUP BY d ORDER BY d",
            null
        ).use { c ->
            while (c.moveToNext()) map[c.getString(0)] = intArrayOf(c.getInt(1), c.getInt(2))
        }
        val out = ArrayList<DayStat>()
        val fmt = java.text.SimpleDateFormat("MM-dd", java.util.Locale.getDefault())
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_MONTH, -(days - 1))
        for (i in 0 until days) {
            val key = fmt.format(cal.time)
            val v = map[key]
            out.add(DayStat(key, v?.get(0) ?: 0, v?.get(1) ?: 0))
            cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
        }
        return out
    }

    fun clearLogs() {
        write.execSQL("DELETE FROM dns_log")
    }

    fun purgeLogs(before: Long): Int {
        return write.delete("dns_log", "ts<?", arrayOf(before.toString()))
    }

    fun distinctDomains(since: Long): Int {
        read.rawQuery("SELECT COUNT(DISTINCT domain) FROM dns_log WHERE ts>=?",
            arrayOf(since.toString())).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    // ---------------- 规则 ----------------

    fun allRules(enabledOnly: Boolean = false): List<RuleItem> =
        queryRules(if (enabledOnly) "enabled=1" else null)

    private fun queryRules(where: String?): List<RuleItem> {
        val sql = "SELECT id,raw,pattern,kind,whitelist,important,enabled,apps,list_id,hits FROM rule" +
                (if (where != null) " WHERE $where" else "")
        val out = ArrayList<RuleItem>(512)
        read.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    RuleItem(
                        id = c.getLong(0),
                        raw = c.getString(1),
                        pattern = c.getString(2),
                        kind = runCatching { RuleKind.valueOf(c.getString(3)) }.getOrDefault(RuleKind.SUFFIX),
                        whitelist = c.getInt(4) == 1,
                        important = c.getInt(5) == 1,
                        enabled = c.getInt(6) == 1,
                        apps = c.getString(7)?.split(','),
                        listId = c.getLong(8),
                        hits = c.getLong(9)
                    )
                )
            }
        }
        return out
    }

    /** 只取用户手工添加的规则（list_id=0），列表页用 */
    fun userRules(): List<RuleItem> = queryRules("list_id=0")

    fun ruleCount(): Int {
        read.rawQuery("SELECT COUNT(*) FROM rule", null).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    /** 批量插入，返回新增条数 */
    fun insertRules(rules: List<RuleItem>): Int {
        if (rules.isEmpty()) return 0
        var added = 0
        val db = write
        db.beginTransaction()
        try {
            val cv = ContentValues()
            for (r in rules) {
                cv.clear()
                cv.put("raw", r.raw)
                cv.put("pattern", r.pattern)
                cv.put("kind", r.kind.name)
                cv.put("whitelist", if (r.whitelist) 1 else 0)
                cv.put("important", if (r.important) 1 else 0)
                cv.put("enabled", if (r.enabled) 1 else 0)
                cv.put("apps", r.apps?.joinToString(","))
                cv.put("list_id", r.listId)
                if (db.insertWithOnConflict("rule", null, cv, SQLiteDatabase.CONFLICT_IGNORE) != -1L) added++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return added
    }

    fun insertRule(r: RuleItem): Long {
        val cv = ContentValues().apply {
            put("raw", r.raw)
            put("pattern", r.pattern)
            put("kind", r.kind.name)
            put("whitelist", if (r.whitelist) 1 else 0)
            put("important", if (r.important) 1 else 0)
            put("enabled", 1)
            put("apps", r.apps?.joinToString(","))
            put("list_id", 0)
        }
        return write.insertWithOnConflict("rule", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun deleteRule(id: Long) = write.delete("rule", "id=?", arrayOf(id.toString()))
    fun deleteRulesByList(listId: Long) = write.delete("rule", "list_id=?", arrayOf(listId.toString()))
    fun setRuleEnabled(id: Long, on: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (on) 1 else 0) }
        write.update("rule", cv, "id=?", arrayOf(id.toString()))
    }

    fun applyHits(hits: Map<String, Long>) {
        if (hits.isEmpty()) return
        val db = write
        db.beginTransaction()
        try {
            for ((raw, n) in hits) {
                db.execSQL("UPDATE rule SET hits=hits+? WHERE raw=?", arrayOf(n, raw))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------------- 订阅 ----------------

    fun allSubs(): List<SubItem> {
        val out = ArrayList<SubItem>()
        read.rawQuery(
            "SELECT id,name,url,enabled,last_update,count,builtin FROM subscription ORDER BY id", null
        ).use { c ->
            while (c.moveToNext()) out.add(
                SubItem(
                    id = c.getLong(0), name = c.getString(1), url = c.getString(2),
                    enabled = c.getInt(3) == 1, lastUpdate = c.getLong(4),
                    count = c.getInt(5), builtin = c.getInt(6) == 1
                )
            )
        }
        return out
    }

    fun addSub(name: String, url: String, builtin: Boolean = false): Long {
        val cv = ContentValues().apply {
            put("name", name); put("url", url); put("enabled", 1); put("builtin", if (builtin) 1 else 0)
        }
        return write.insertWithOnConflict("subscription", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun updateSub(id: Long, count: Int, ts: Long) {
        val cv = ContentValues().apply { put("count", count); put("last_update", ts) }
        write.update("subscription", cv, "id=?", arrayOf(id.toString()))
    }

    fun setSubEnabled(id: Long, on: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (on) 1 else 0) }
        write.update("subscription", cv, "id=?", arrayOf(id.toString()))
    }

    fun deleteSub(id: Long) {
        write.delete("subscription", "id=?", arrayOf(id.toString()))
        deleteRulesByList(id)
    }
}
