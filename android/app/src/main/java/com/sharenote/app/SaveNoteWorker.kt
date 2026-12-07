package com.sharenote.app

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.firestore

class SaveNoteWorker(
    appContext: Context,
    params: WorkerParameters,
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val text = inputData.getString(KEY_TEXT)?.trim().orEmpty()
        val workspaceId = WorkspaceConfig.get(applicationContext)
        if (text.isEmpty() || workspaceId.isEmpty()) {
            return Result.failure()
        }

        return try {
            val payload = mapOf(
                "text" to text,
                "createdAt" to FieldValue.serverTimestamp(),
            )
            val task = Firebase.firestore
                .collection("workspaces")
                .document(workspaceId)
                .collection("notes")
                .add(payload)
            Tasks.await(task)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount >= MAX_ATTEMPTS) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val KEY_TEXT = "note_text"
        private const val MAX_ATTEMPTS = 5
    }
}
