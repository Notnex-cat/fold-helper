package com.notnex.gestureguard

import android.app.job.JobParameters
import android.app.job.JobService

class GuardJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Guard.sync(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
