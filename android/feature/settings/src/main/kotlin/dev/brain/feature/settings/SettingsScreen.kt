package dev.brain.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Outbox
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.brain.core.data.CaptureRepository
import dev.brain.core.data.LiveStatus
import dev.brain.core.data.LiveUpdates
import dev.brain.core.data.NotesRepository
import dev.brain.core.data.SessionRepository
import dev.brain.core.designsystem.BrainCard
import dev.brain.core.designsystem.ListRow
import dev.brain.core.designsystem.SectionLabel
import dev.brain.core.model.Scope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val session: SessionRepository,
    private val captures: CaptureRepository,
    private val notes: NotesRepository,
    live: LiveUpdates,
) : ViewModel() {
    val connection = session.connection
    val pending = captures.pending
    val liveStatus = live.status
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    init { viewModelScope.launch { runCatching { session.refreshScope() } } }

    fun sendNow() = viewModelScope.launch {
        _message.value = if (captures.flush()) "Everything is sent." else "Still offline. It will retry on its own."
    }

    fun clearCache() = viewModelScope.launch { notes.clearCache(); _message.value = "Offline copies removed." }

    fun disconnect() = viewModelScope.launch { captures.discardAll(); notes.clearCache(); session.disconnect() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onDisconnected: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val conn by vm.connection.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val live by vm.liveStatus.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(conn) { if (conn == null) onDisconnected() }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } })
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val c = conn ?: return@Column
            SectionLabel("Connection")
            BrainCard(Modifier.fillMaxWidth(), padding = PaddingValues(6.dp)) {
                Column {
                    ListRow("Brain", subtitle = c.serverUrl, icon = Icons.Outlined.CloudQueue)
                    ListRow(
                        "Live updates",
                        subtitle = when (live) { LiveStatus.LIVE -> "Connected"; LiveStatus.CONNECTING -> "Connecting"; LiveStatus.RETRYING -> "Trying to reconnect"; LiveStatus.OFF -> "Paused while the app is closed" },
                        icon = Icons.Outlined.Sync,
                    )
                    ListRow(
                        c.deviceName,
                        subtitle = "${scopeText(c.scope)} · paired ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(c.pairedAt))}",
                        icon = Icons.Outlined.Key,
                    )
                }
            }
            Text(
                "You can rename this phone, change what it may do, or revoke it in the web app under Settings › Devices and access.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            SectionLabel("Offline")
            BrainCard(Modifier.fillMaxWidth(), padding = PaddingValues(6.dp)) {
                Column {
                    ListRow(
                        if (pending.isEmpty()) "No captures waiting" else "${pending.size} capture${if (pending.size == 1) "" else "s"} waiting",
                        subtitle = "Captures made offline are sent automatically.",
                        icon = Icons.Outlined.Outbox,
                        onClick = { vm.sendNow() },
                        trailing = { if (pending.isNotEmpty()) TextButton(onClick = { vm.sendNow() }) { Text("Send now") } },
                    )
                    ListRow("Remove offline copies", subtitle = "Notes you opened are kept so you can read them offline.", icon = Icons.Outlined.DeleteSweep, onClick = { vm.clearCache() })
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 4.dp)) }
            SectionLabel("This phone")
            BrainCard(Modifier.fillMaxWidth(), padding = PaddingValues(6.dp)) {
                ListRow("Disconnect", subtitle = "Forget the key on this phone. Revoke it in the web app too.", icon = Icons.Outlined.LinkOff, onClick = { confirm = true })
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Disconnect this phone?") },
            text = {
                Text(
                    if (pending.isEmpty()) "You'll need a new pairing code to connect again."
                    else "${pending.size} capture(s) haven't been sent yet and will be lost. You'll need a new pairing code to connect again.",
                )
            },
            confirmButton = { TextButton(onClick = { confirm = false; vm.disconnect() }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

private fun scopeText(s: Scope) = when (s) {
    Scope.READ -> "Read only"
    Scope.WRITE -> "Read and write"
    Scope.FULL -> "Full access"
}
