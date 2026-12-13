package dev.brain.core.data

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.brain.core.model.VaultEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

enum class LiveStatus { OFF, CONNECTING, LIVE, RETRYING }

/**
 * Listens to the brain's live event stream while the app is on screen, so open notes
 * and lists update when you edit on the computer. Stops in the background to save battery.
 */
@Singleton
class LiveUpdates @Inject constructor(
    private val session: SessionRepository,
    private val captures: CaptureRepository,
    @AppScope private val scope: CoroutineScope,
) : DefaultLifecycleObserver {
    private val eventsFlow = MutableSharedFlow<VaultEvent>(extraBufferCapacity = 64)
    private val statusFlow = MutableStateFlow(LiveStatus.OFF)
    private var job: Job? = null

    val events: SharedFlow<VaultEvent> = eventsFlow.asSharedFlow()
    val status: StateFlow<LiveStatus> = statusFlow.asStateFlow()

    fun install() {
        scope.launch(Dispatchers.Main) { ProcessLifecycleOwner.get().lifecycle.addObserver(this@LiveUpdates) }
    }

    override fun onStart(owner: LifecycleOwner) = start()
    override fun onStop(owner: LifecycleOwner) = stop()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            var wait = 2_000L
            while (isActive) {
                if (session.connection.value == null) { statusFlow.value = LiveStatus.OFF; delay(3_000); continue }
                statusFlow.value = LiveStatus.CONNECTING
                try {
                    // Each (re)connect is a good moment to send anything captured offline.
                    launch { captures.flush() }
                    session.client().events().collect {
                        statusFlow.value = LiveStatus.LIVE
                        wait = 2_000L
                        eventsFlow.emit(it)
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
                statusFlow.value = LiveStatus.RETRYING
                delay(wait)
                wait = (wait * 2).coerceAtMost(60_000L)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        statusFlow.value = LiveStatus.OFF
    }

    suspend fun restart() = withContext(Dispatchers.Default) { stop(); start() }
}
