package com.agyclient.app.launch

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.agyclient.app.MainActivity

/**
 * Trampoline activity exposing "Ask Antigravity" in the system text selection menu
 * (`Intent.ACTION_PROCESS_TEXT`). Forwards selected text to [MainActivity]'s composer.
 */
class ProcessTextActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val selectedText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (selectedText.isNotEmpty()) {
            val forward = Intent(this, MainActivity::class.java).apply {
                action = MainActivity.ACTION_INCOMING_TEXT
                putExtra(MainActivity.EXTRA_INCOMING_TEXT, selectedText)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
            runCatching { startActivity(forward) }
        }
        finish()
    }
}
