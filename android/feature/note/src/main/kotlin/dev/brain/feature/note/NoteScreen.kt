package dev.brain.feature.note

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.brain.core.data.LiveUpdates
import dev.brain.core.data.NotesRepository
import dev.brain.core.data.SessionRepository
import dev.brain.core.designsystem.Banner
import dev.brain.core.designsystem.BrainCard
import dev.brain.core.designsystem.ListRow
import dev.brain.core.designsystem.MonoFamily
import dev.brain.core.designsystem.SectionLabel
import dev.brain.core.model.Backlink
import dev.brain.core.model.Note
import dev.brain.core.network.BrainApiException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NoteState(
    val path: String,
    val note: Note? = null,
    val blocks: List<Block> = emptyList(),
    val backlinks: List<Backlink> = emptyList(),
    val loading: Boolean = true,
    val offline: Boolean = false,
    val error: String? = null,
    val pinned: Boolean = false,
    val canWrite: Boolean = true,
    val editing: Boolean = false,
    val draft: String = "",
    val saving: Boolean = false,
    /** The note changed on another device while you were editing. */
    val conflict: Boolean = false,
    /** It changed elsewhere while you were only reading; we reloaded it. */
    val changedElsewhere: Boolean = false,
)

@HiltViewModel
class NoteViewModel @Inject constructor(
    saved: SavedStateHandle,
    private val notes: NotesRepository,
    session: SessionRepository,
    live: LiveUpdates,
) : ViewModel() {
    private val path: String = checkNotNull(saved.get<String>("path"))
    private val _state = MutableStateFlow(NoteState(path, canWrite = session.connection.value?.scope?.canWrite ?: false))
    val state = _state.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()
    private val _open = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** Paths to open next, from tapped [[links]]. */
    val open = _open.asSharedFlow()

    init {
        load()
        viewModelScope.launch {
            live.events.collect { e ->
                val touches = e.path == path || e.from == path
                if (!touches) return@collect
                if (e.type == "rename" && e.to != null) { _messages.tryEmit("This note was moved to ${e.to}"); return@collect }
                val current = _state.value.note
                if (e.etag != null && e.etag == current?.etag) return@collect
                if (_state.value.editing) _state.update { it.copy(conflict = true) } else { load(quiet = true); _state.update { it.copy(changedElsewhere = true) } }
            }
        }
    }

    fun load(quiet: Boolean = false) {
        if (!quiet) _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val n = notes.note(path)
                val pins = runCatching { notes.pins().value.paths }.getOrDefault(emptyList())
                _state.update { it.copy(note = n.value, blocks = parseMarkdown(n.value.content), loading = false, offline = n.offline, pinned = path in pins) }
                val bl = runCatching { notes.backlinks(path).value }.getOrDefault(emptyList())
                _state.update { it.copy(backlinks = bl.distinctBy { b -> b.source }) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = if (e is BrainApiException && e.status == 404) "This note doesn't exist any more." else "Couldn't open this note.") }
            }
        }
    }

    fun edit() { val n = _state.value.note ?: return; _state.update { it.copy(editing = true, draft = n.content, changedElsewhere = false) } }
    fun onDraft(v: String) = _state.update { it.copy(draft = v) }
    fun cancelEdit() = _state.update { it.copy(editing = false, conflict = false) }

    fun save(overwrite: Boolean = false) {
        val s = _state.value
        val n = s.note ?: return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                val etag = if (overwrite) notes.note(path).value.etag else n.etag
                val saved = notes.save(path, s.draft, etag)
                val updated = n.copy(content = s.draft, etag = saved.etag)
                _state.update { it.copy(note = updated, blocks = parseMarkdown(updated.content), editing = false, saving = false, conflict = false) }
                _messages.tryEmit("Saved")
            } catch (e: BrainApiException) {
                if (e.isStale) _state.update { it.copy(saving = false, conflict = true) }
                else { _state.update { it.copy(saving = false) }; _messages.tryEmit(if (e.isScope) "This phone's key can only read." else e.message ?: "Couldn't save") }
            } catch (e: Exception) {
                _state.update { it.copy(saving = false) }
                _messages.tryEmit("Couldn't reach the brain. Your text is still here; try again when you're online.")
            }
        }
    }

    /** Throw away the draft and show the latest version from the server. */
    fun takeTheirs() { _state.update { it.copy(editing = false, conflict = false) }; load() }

    fun togglePin() {
        val want = !_state.value.pinned
        _state.update { it.copy(pinned = want) }
        viewModelScope.launch {
            runCatching { notes.setPinned(path, want) }.onFailure {
                _state.update { s -> s.copy(pinned = !want) }
                _messages.tryEmit("Couldn't change the pin")
            }
        }
    }

    /** Resolve a [[link]] the same way the web app does: exact path, then the shortest match by name. */
    fun followLink(target: String) {
        viewModelScope.launch {
            val files = runCatching { notes.tree().value.files }.getOrDefault(emptyList())
            val clean = target.removeSuffix(".md")
            val hit = files.firstOrNull { it.path.equals("$clean.md", true) || it.path.equals(clean, true) }
                ?: files.filter { it.path.substringAfterLast('/').removeSuffix(".md").equals(clean.substringAfterLast('/'), true) }.minByOrNull { it.path.length }
            if (hit != null) _open.tryEmit(hit.path) else _messages.tryEmit("\"$target\" doesn't exist yet")
        }
    }

    fun dismissChanged() = _state.update { it.copy(changedElsewhere = false) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteScreen(onBack: () -> Unit, onOpenNote: (String) -> Unit, vm: NoteViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.open.collect(onOpenNote) }
    BackHandler(enabled = state.editing) { vm.cancelEdit() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(state.note?.title ?: state.path.substringAfterLast('/').removeSuffix(".md"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { if (state.editing) vm.cancelEdit() else onBack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    if (state.editing) {
                        if (state.saving) CircularProgressIndicator(Modifier.padding(12.dp).height(20.dp), strokeWidth = 2.dp)
                        else IconButton(onClick = { vm.save() }) { Icon(Icons.Outlined.Check, "Save") }
                    } else if (state.note != null) {
                        IconButton(onClick = vm::togglePin) { Icon(if (state.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, if (state.pinned) "Unpin" else "Pin") }
                        if (state.canWrite && !state.offline) IconButton(onClick = vm::edit) { Icon(Icons.Outlined.Edit, "Edit") }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading && state.note == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null && state.note == null -> Column(Modifier.padding(20.dp)) {
                    Text(state.error!!, style = MaterialTheme.typography.bodyLarge)
                    TextButton(onClick = { vm.load() }) { Text("Try again") }
                }
                state.editing -> TextField(
                    value = state.draft,
                    onValueChange = vm::onDraft,
                    textStyle = TextStyle(fontFamily = MonoFamily, fontSize = MaterialTheme.typography.bodyMedium.fontSize, lineHeight = MaterialTheme.typography.bodyMedium.lineHeight),
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    modifier = Modifier.fillMaxSize().imePadding(),
                )
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
                    if (state.offline) { Banner("Offline copy. Editing comes back when you're connected."); Spacer(Modifier.height(12.dp)) }
                    if (state.changedElsewhere) { Banner("Updated from another device.") { TextButton(onClick = vm::dismissChanged) { Text("OK") } }; Spacer(Modifier.height(12.dp)) }
                    val folder = state.path.substringBeforeLast('/', "")
                    if (folder.isNotEmpty()) Text(folder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    MarkdownView(
                        state.blocks,
                        onWikiLink = vm::followLink,
                        onUrl = { url -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } },
                    )
                    if (state.backlinks.isNotEmpty()) {
                        Spacer(Modifier.height(24.dp))
                        SectionLabel("Linked from ${state.backlinks.size} note${if (state.backlinks.size == 1) "" else "s"}")
                        BrainCard(Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(6.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                state.backlinks.take(20).forEach { b ->
                                    ListRow(b.source.substringAfterLast('/').removeSuffix(".md"), subtitle = b.context.trim().take(140).ifEmpty { null }, icon = Icons.Outlined.Link, onClick = { onOpenNote(b.source) })
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(48.dp))
                }
            }
        }
    }

    if (state.conflict) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("This note changed on another device") },
            text = { Text("Keep your version and replace theirs, or throw away your edits and load the latest.") },
            confirmButton = { TextButton(onClick = { vm.save(overwrite = true) }) { Text("Keep mine") } },
            dismissButton = { TextButton(onClick = vm::takeTheirs) { Text("Load latest") } },
        )
    }
}
