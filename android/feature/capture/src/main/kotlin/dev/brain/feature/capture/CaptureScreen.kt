package dev.brain.feature.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.brain.core.data.CaptureOutcome
import dev.brain.core.data.CaptureRepository
import dev.brain.core.data.SessionRepository
import dev.brain.core.designsystem.PillChip
import dev.brain.core.model.CaptureTarget
import dev.brain.core.network.BrainApiException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CaptureState(
    val text: String = "",
    val title: String = "",
    val target: CaptureTarget = CaptureTarget.DAILY,
    val saving: Boolean = false,
    val error: String? = null,
    val canWrite: Boolean = true,
)

@HiltViewModel
class CaptureViewModel @Inject constructor(
    private val captures: CaptureRepository,
    session: SessionRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(CaptureState(canWrite = session.connection.value?.scope?.canWrite ?: false))
    val state = _state.asStateFlow()
    private val _done = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** Emits a short confirmation when the capture is safe, then the screen closes. */
    val done = _done.asSharedFlow()

    private var prefilled = false
    fun prefill(text: String?) {
        if (prefilled || text.isNullOrBlank()) return
        prefilled = true
        _state.update { it.copy(text = text) }
    }

    fun onText(v: String) = _state.update { it.copy(text = v, error = null) }
    fun onTitle(v: String) = _state.update { it.copy(title = v.take(80)) }
    fun onTarget(t: CaptureTarget) = _state.update { it.copy(target = t) }

    fun save() {
        val s = _state.value
        if (s.text.isBlank() || s.saving) return
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                val title = s.title.trim().ifEmpty { null }.takeIf { s.target == CaptureTarget.NEW }
                when (val r = captures.capture(s.text.trim(), s.target, title = title)) {
                    is CaptureOutcome.Sent -> _done.tryEmit(if (s.target == CaptureTarget.DAILY) "Added to today's note" else "Saved as ${r.path.substringAfterLast('/').removeSuffix(".md")}")
                    CaptureOutcome.Queued -> _done.tryEmit("Saved on your phone. It goes to your brain when you're back online.")
                }
            } catch (e: BrainApiException) {
                _state.update { it.copy(saving = false, error = if (e.isScope) "This phone's key can only read. Change it to read and write in the web app." else e.message) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(onClose: (message: String?) -> Unit, initialText: String? = null, vm: CaptureViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(initialText) { vm.prefill(initialText) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(Unit) { vm.done.collect { onClose(it) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Capture") },
                navigationIcon = { IconButton(onClick = { onClose(null) }) { Icon(Icons.Outlined.Close, "Close") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillChip("Today's note", state.target == CaptureTarget.DAILY, { vm.onTarget(CaptureTarget.DAILY) })
                PillChip("New note", state.target == CaptureTarget.NEW, { vm.onTarget(CaptureTarget.NEW) })
            }
            if (state.target == CaptureTarget.NEW) {
                OutlinedTextField(state.title, vm::onTitle, label = { Text("Title (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            OutlinedTextField(
                value = state.text,
                onValueChange = vm::onText,
                placeholder = { Text("What's on your mind?") },
                modifier = Modifier.fillMaxWidth().weight(1f).focusRequester(focus),
                shape = MaterialTheme.shapes.medium,
            )
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (!state.canWrite) Text("This phone's key is read only, so captures will be refused. You can change that in the web app.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Button(onClick = vm::save, enabled = state.text.isNotBlank() && !state.saving, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                if (state.saving) CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp) else Text("Save")
            }
        }
    }
}
