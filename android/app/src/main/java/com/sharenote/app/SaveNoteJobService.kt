package com.sharenote.app

import android.app.job.JobParameters
import android.app.job.JobService
import java.util.concurrent.Executors

class SaveNoteJobService : JobService() {
    private val executor = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters): Boolean {
        executor.execute {
            val allSynced = NoteRepository.flushPendingSync(applicationContext)
            jobFinished(params, !allSynced)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
