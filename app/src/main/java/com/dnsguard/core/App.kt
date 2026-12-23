package com.dnsguard.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import android.app.Application

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        Notify.init(this)

        CoroutineScope(Dispatchers.IO).launch {
            RuleImporter.ensureBuiltin(this@App)
            cleanOldLogs()
            com.dnsguard.rules.RuleEngine.reload()
            Subscriptions.schedule(this@App)
        }
    }

    private fun cleanOldLogs() {
        val keep = com.dnsguard.data.Prefs.retentionDays.coerceIn(1, 90)
        val before = System.currentTimeMillis() - keep * 86_400_000L
        runCatching { com.dnsguard.data.Db.purgeLogs(before) }
    }

    companion object {
        lateinit var instance: App
            private set
        val ctx: Context get() = instance.applicationContext
    }
}
