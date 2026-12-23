package com.dnsguard.core

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat

object Notify {
    private lateinit var appCtx: Context

    fun init(ctx: Context) { appCtx = ctx.applicationContext }

    fun manager(ctx: Context = appCtx): NotificationManagerCompat =
        NotificationManagerCompat.from(ctx)

    fun system(ctx: Context = appCtx): NotificationManager =
        ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
}
