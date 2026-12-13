package dev.brain.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import dagger.hilt.android.AndroidEntryPoint
import dev.brain.core.designsystem.BrainTheme

/** What the app was opened for, from a widget, the tile, a QR code or the share sheet. */
sealed interface Entry {
    data class Pair(val link: String) : Entry
    data class Capture(val text: String?) : Entry
    data object Daily : Entry
    data object Search : Entry
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val entry = mutableStateOf<Entry?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) entry.value = parse(intent)
        setContent {
            BrainTheme {
                BrainNavHost(entry = entry.value, onEntryHandled = { entry.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        entry.value = parse(intent)
    }

    companion object {
        fun parse(intent: Intent?): Entry? {
            intent ?: return null
            if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val joined = listOfNotNull(subject?.takeIf { it.isNotBlank() && text?.contains(it) != true }, text)
                    .joinToString("\n").trim()
                return Entry.Capture(joined.ifEmpty { null })
            }
            val uri: Uri = intent.data ?: return null
            if (uri.scheme != "brain") return null
            return when (uri.host) {
                "pair" -> Entry.Pair(uri.toString())
                "capture" -> Entry.Capture(uri.getQueryParameter("text"))
                "daily" -> Entry.Daily
                "search" -> Entry.Search
                else -> null
            }
        }
    }
}
