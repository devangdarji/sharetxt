package com.sharenote.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

class ShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/plain") == true) {
            val sharedText = extractSharedText(intent)
            val workspaceId = WorkspaceConfig.get(applicationContext)

            when {
                workspaceId.isEmpty() -> {
                    Toast.makeText(
                        applicationContext,
                        "Open Sharenote once to set your Workspace Key",
                        Toast.LENGTH_LONG
                    ).show()
                }
                sharedText.isEmpty() -> {
                    Toast.makeText(applicationContext, "Nothing to save", Toast.LENGTH_SHORT).show()
                }
                else -> {
                    NoteRepository.enqueueSaveNote(applicationContext, sharedText)
                    Toast.makeText(applicationContext, "Saved!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun extractSharedText(intent: Intent): String {
        val body = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        return when {
            body.isEmpty() -> subject
            subject.isEmpty() || body.contains(subject, ignoreCase = true) -> body
            else -> "$subject\n$body"
        }
    }
}
