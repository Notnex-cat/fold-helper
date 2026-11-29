package com.notnex.foldhelper

import android.app.job.JobInfo
import android.content.ComponentName
import android.content.Context
import android.net.Uri

/**
 * Задание, которое срабатывает при изменении любого из [uris]. Триггер по URI одноразовый, поэтому
 * после каждого срабатывания задание ставится заново. Нулевые задержки система сама поднимает до минимума.
 */
fun contentTriggerJob(context: Context, jobId: Int, service: Class<*>, uris: List<Uri>): JobInfo =
    JobInfo.Builder(jobId, ComponentName(context, service))
        .apply { uris.forEach { addTriggerContentUri(JobInfo.TriggerContentUri(it, 0)) } }
        .setTriggerContentUpdateDelay(0)
        .setTriggerContentMaxDelay(0)
        .build()
