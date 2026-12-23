package com.dnsguard.core

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dnsguard.data.Db
import com.dnsguard.data.SubItem
import com.dnsguard.rules.RuleEngine
import java.util.concurrent.TimeUnit

object Subscriptions {

    private const val WORK_NAME = "sub_update"

    fun schedule(ctx: Context) {
        runCatching {
            val req = PeriodicWorkRequestBuilder<SubWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }

    /** 更新单个订阅，返回 (新增条数, 错误信息) */
    fun update(ctx: Context, sub: SubItem): Pair<Int, String?> {
        val text = if (sub.builtin) {
            runCatching { ctx.assets.open("builtin_rules.txt").bufferedReader().use { it.readText() } }.getOrNull()
        } else {
            RuleImporter.fetch(sub.url)
        } ?: return 0 to "下载失败，请检查网络或订阅地址"

        val rules = RuleImporter.parseLines(text, sub.id)
        if (rules.isEmpty()) return 0 to "未解析到有效规则"

        Db.deleteRulesByList(sub.id)
        Db.insertRules(rules)
        Db.updateSub(sub.id, rules.size, System.currentTimeMillis())
        return rules.size to null
    }

    /** 更新所有启用的订阅；返回成功更新的订阅数 */
    fun updateAll(ctx: Context): Int {
        var ok = 0
        for (s in Db.allSubs()) {
            if (!s.enabled) continue
            val (n, err) = update(ctx, s)
            if (err == null && n > 0) ok++
        }
        RuleEngine.reload()
        return ok
    }
}

class SubWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        return runCatching {
            Subscriptions.updateAll(applicationContext)
            Result.success()
        }.getOrDefault(Result.retry())
    }
}
