package com.sharenote.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

class ShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/plain") == true) {
            val (title, text) = extractTitleAndText(intent)
            val workspaceId = WorkspaceConfig.get(applicationContext)

            when {
                workspaceId.isEmpty() -> {
                    Toast.makeText(
                        applicationContext,
                        "Open Sharetxt once to set your access code",
                        Toast.LENGTH_LONG
                    ).show()
                }
                title.isEmpty() && text.isEmpty() -> {
                    Toast.makeText(applicationContext, "Nothing to save", Toast.LENGTH_SHORT).show()
                }
                else -> {
                    NoteRepository.queueOfflineNote(applicationContext, workspaceId, title, text)
                    val msg = if (NoteRepository.isOnline(applicationContext)) {
                        "Saved!"
                    } else {
                        "Saved offline · Will sync when online"
                    }
                    Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }

        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun extractTitleAndText(intent: Intent): Pair<String, String> {
        val body = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        return when {
            body.isEmpty() -> "" to subject
            subject.isEmpty() || body.equals(subject, ignoreCase = true) -> "" to body
            else -> subject to body
        }
    }
}
