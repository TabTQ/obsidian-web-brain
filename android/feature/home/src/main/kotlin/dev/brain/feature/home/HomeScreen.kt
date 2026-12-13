package dev.brain.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.brain.core.designsystem.Banner
import dev.brain.core.designsystem.BrainCard
import dev.brain.core.designsystem.BrainColors
import dev.brain.core.designsystem.BrandMark
import dev.brain.core.designsystem.EmptyState
import dev.brain.core.designsystem.IconTile
import dev.brain.core.designsystem.ListRow
import dev.brain.core.designsystem.SearchBarButton
import dev.brain.core.designsystem.SectionLabel
import dev.brain.core.model.TreeFile
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

data class HomeState(
    val loading: Boolean = true,
    val pinned: List<TreeFile> = emptyList(),
    val recent: List<TreeFile> = emptyList(),
    val offline: Boolean = false,
    val revoked: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val notes: NotesRepository,
    private val session: SessionRepository,
    captures: CaptureRepository,
    live: LiveUpdates,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state = _state.asStateFlow()
    val pendingCaptures = captures.pending.map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val liveStatus = live.status
    val deviceName: String get() = session.connection.value?.deviceName.orEmpty()

    init {
        refresh()
        @OptIn(FlowPreview::class)
        // Refresh the lists when notes change on another device.
        viewModelScope.launch { live.events.debounce(800).collect { refresh(quiet = true) } }
    }

    fun refresh(quiet: Boolean = false) {
        if (!quiet) _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val tree = notes.tree()
                val pins = runCatching { notes.pins() }.getOrNull()
                val byPath = tree.value.files.associateBy { it.path }
                val pinned = pins?.value?.paths?.mapNotNull { byPath[it] }.orEmpty()
                val recent = tree.value.files.filter { it.isNote }.sortedByDescending { it.mtime }.take(12)
                _state.update { HomeState(loading = false, pinned = pinned, recent = recent, offline = tree.offline) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, revoked = session.isRevoked(e), error = e.message ?: "Couldn't load your notes.") }
            }
        }
    }

    suspend fun dailyPath(): String? = runCatching { notes.dailyPath() }.getOrNull()
    fun forget() = session.disconnect()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenNote: (String) -> Unit,
    onSearch: () -> Unit,
    onCapture: () -> Unit,
    onSettings: () -> Unit,
    onOpenDaily: (suspend () -> String?) -> Unit,
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val pending by vm.pendingCaptures.collectAsStateWithLifecycle()
    val live by vm.liveStatus.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh(quiet = true) }

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onCapture, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("Capture") })
        },
    ) { padding ->
        PullToRefreshBox(isRefreshing = state.loading, onRefresh = { vm.refresh() }, modifier = Modifier.padding(padding)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BrandMark()
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Brain", style = MaterialTheme.typography.titleLarge)
                            LiveLabel(live)
                        }
                        IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings") }
                    }
                }
                item { SearchBarButton("Search your notes", onSearch) }
                if (state.revoked) item {
                    Banner("This phone's key no longer works. It may have been revoked in the web app.", color = MaterialTheme.colorScheme.error) {
                        TextButton(onClick = vm::forget) { Text("Pair again") }
                    }
                } else if (state.offline) item {
                    Banner("Offline. Showing the notes you opened last time.")
                } else if (state.error != null) item {
                    Banner(state.error!!, color = MaterialTheme.colorScheme.error) { TextButton(onClick = { vm.refresh() }) { Text("Retry") } }
                }
                if (pending > 0) item {
                    Banner(if (pending == 1) "1 capture is waiting to be sent." else "$pending captures are waiting to be sent.", color = BrainColors.Teal)
                }
                item {
                    BrainCard(Modifier.fillMaxWidth(), onClick = { onOpenDaily { vm.dailyPath() } }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconTile(Icons.Outlined.CalendarToday)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Today", style = MaterialTheme.typography.titleMedium)
                                Text(DateFormat.getDateInstance(DateFormat.FULL).format(Date()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (state.pinned.isNotEmpty()) {
                    item { SectionLabel("Pinned") }
                    item {
                        BrainCard(Modifier.fillMaxWidth(), padding = PaddingValues(6.dp)) {
                            Column { state.pinned.forEach { f -> ListRow(f.title, subtitle = f.folder.ifEmpty { null }, icon = Icons.Outlined.PushPin, onClick = { onOpenNote(f.path) }) } }
                        }
                    }
                }
                item { SectionLabel("Recently edited") }
                if (!state.loading && state.recent.isEmpty() && state.error == null) item {
                    EmptyState("No notes yet", "Capture a thought and it lands in today's note.", icon = Icons.Outlined.Description)
                }
                items(state.recent, key = { it.path }) { f ->
                    BrainCard(Modifier.fillMaxWidth(), padding = PaddingValues(6.dp)) {
                        ListRow(f.title, subtitle = listOfNotNull(f.folder.ifEmpty { null }, relative(f.mtime)).joinToString(" · "), icon = Icons.Outlined.Description, onClick = { onOpenNote(f.path) })
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveLabel(status: LiveStatus) {
    val (color, text) = when (status) {
        LiveStatus.LIVE -> BrainColors.Ok to "Live"
        LiveStatus.CONNECTING -> BrainColors.Warn to "Connecting"
        LiveStatus.RETRYING -> BrainColors.Warn to "Reconnecting"
        LiveStatus.OFF -> MaterialTheme.colorScheme.outline to "Paused"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun relative(t: Long): String {
    if (t <= 0) return ""
    val mins = (System.currentTimeMillis() - t) / 60_000
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "$mins min ago"
        mins < 60 * 24 -> "${mins / 60} h ago"
        mins < 60 * 24 * 7 -> "${mins / (60 * 24)} d ago"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(t))
    }
}
