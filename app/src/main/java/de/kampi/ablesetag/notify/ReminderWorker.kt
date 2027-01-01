/*
 * Ablesetag – Zähler ablesen & protokollieren
 * Copyright (C) 2027 Daniel Kampert
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of
 * the GNU General Public License as published by the Free Software Foundation, either
 * version 3 of the License, or (at your option) any later version. See LICENSE for details.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package de.kampi.ablesetag.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.kampi.ablesetag.Graph
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterData
import de.kampi.ablesetag.domain.ReminderPlan
import de.kampi.ablesetag.domain.ReminderSettings
import de.kampi.ablesetag.ui.MainActivity
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Shows the reminder at the set time and repeats it every day until all meters are read. */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = Graph.settings.reminder.first()
        val due = dueMeters(settings, Graph.meters.snapshot(), LocalDateTime.now())
        if (due.isNotEmpty()) show(applicationContext, due)
        plan(applicationContext, settings, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        private const val NAME = "reminder"
        private const val CHANNEL = "reminders"
        private const val ID = 1

        fun dueMeters(settings: ReminderSettings, data: MeterData, now: LocalDateTime): List<Meter> {
            val plan = ReminderPlan(settings)
            return data.meters.filter { m -> plan.isDue(now, data.of(m.id).lastOrNull()?.time?.let(::day), day(m.createdAt)) }
        }

        private fun day(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

        /** Plans the next check. Called at the start, after every check and when the settings change. */
        fun plan(context: Context, settings: ReminderSettings, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
            val wm = WorkManager.getInstance(context)
            val now = LocalDateTime.now()
            val next = ReminderPlan(settings).nextCheck(now)
            if (next == null) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val request = OneTimeWorkRequestBuilder<ReminderWorker>()
                .setInitialDelay(Duration.between(now, next).toMillis() + 1000, TimeUnit.MILLISECONDS)
                .build()
            wm.enqueueUniqueWork(NAME, policy, request)
        }

        private fun show(ctx: Context, due: List<Meter>) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            ensureChannel(ctx)
            fun open(request: Int, meter: Meter?) = PendingIntent.getActivity(
                ctx, request,
                Intent(ctx, MainActivity::class.java).apply { meter?.let { putExtra(MainActivity.EXTRA_CAPTURE, it.id) } },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val text = ctx.getString(R.string.reminder_text, due.joinToString(", ") { it.name })
            val notification = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ablesetag)
                .setContentTitle(ctx.getString(R.string.reminder_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open(0, null))
                .addAction(0, ctx.getString(R.string.reminder_action), open(1, due.first()))
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(ctx).notify(ID, notification)
        }

        /** Removes the reminder as soon as nothing is due any more. */
        fun clear(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID)

        fun ensureChannel(ctx: Context) {
            val channel = NotificationChannel(CHANNEL, ctx.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.reminder_channel_description)
            }
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
