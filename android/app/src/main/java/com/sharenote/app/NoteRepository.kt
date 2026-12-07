package com.sharenote.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.firestore
import java.util.concurrent.TimeUnit

data class NoteItem(
    val id: String,
    val text: String,
    val createdAt: Timestamp?,
)

object WorkspaceConfig {
    private const val PREFS_NAME = "sharenote_prefs"
    private const val KEY_WORKSPACE_ID = "workspace_id"
    private const val KEY_WAS_CLEARED = "workspace_cleared"

    fun get(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_WORKSPACE_ID, "")?.trim().orEmpty()
        if (saved.isNotEmpty()) return saved
        if (prefs.getBoolean(KEY_WAS_CLEARED, false)) return ""
        return BuildConfig.WORKSPACE_ID.trim()
    }

    fun set(context: Context, workspaceId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WORKSPACE_ID, workspaceId.trim())
            .putBoolean(KEY_WAS_CLEARED, false)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_WORKSPACE_ID)
            .putBoolean(KEY_WAS_CLEARED, true)
            .apply()
    }
}

object NoteRepository {
    private fun notesCollection(workspaceId: String) =
        Firebase.firestore
            .collection("workspaces")
            .document(workspaceId)
            .collection("notes")

    fun enqueueSaveNote(context: Context, text: String) {
        val request = OneTimeWorkRequestBuilder<SaveNoteWorker>()
            .setInputData(workDataOf(SaveNoteWorker.KEY_TEXT to text))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueue(request)
    }

    fun addNote(
        workspaceId: String,
        text: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val payload = mapOf(
            "text" to text,
            "createdAt" to FieldValue.serverTimestamp(),
        )
        notesCollection(workspaceId)
            .add(payload)
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener { err -> onError(err.message ?: "Failed to save note") }
    }

    fun deleteNote(
        workspaceId: String,
        noteId: String,
        onError: (String) -> Unit,
    ) {
        notesCollection(workspaceId)
            .document(noteId)
            .delete()
            .addOnFailureListener { err -> onError(err.message ?: "Failed to delete note") }
    }

    fun observeNotes(
        workspaceId: String,
        onUpdate: (List<NoteItem>) -> Unit,
        onError: (String) -> Unit,
    ): ListenerRegistration {
        return notesCollection(workspaceId)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(200)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error.message ?: "Sync error")
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    NoteItem(
                        id = doc.id,
                        text = doc.getString("text").orEmpty(),
                        createdAt = doc.getTimestamp("createdAt"),
                    )
                }.orEmpty()
                onUpdate(list)
            }
    }
}
