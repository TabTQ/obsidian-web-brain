package dev.brain.app

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.brain.core.data.NotesRepository
import dev.brain.core.data.SessionRepository
import dev.brain.feature.capture.CaptureScreen
import dev.brain.feature.connect.ConnectScreen
import dev.brain.feature.home.HomeScreen
import dev.brain.feature.note.NoteScreen
import dev.brain.feature.search.SearchScreen
import dev.brain.feature.settings.SettingsScreen
import javax.inject.Inject
import kotlinx.coroutines.launch

object Routes {
    const val CONNECT = "connect?link={link}"
    const val HOME = "home"
    const val SEARCH = "search"
    const val NOTE = "note/{path}"
    const val CAPTURE = "capture?text={text}"
    const val SETTINGS = "settings"
    const val DAILY = "daily"

    fun connect(link: String? = null) = if (link == null) "connect" else "connect?link=${Uri.encode(link)}"
    fun note(path: String) = "note/${Uri.encode(path)}"
    fun capture(text: String? = null) = if (text == null) "capture" else "capture?text=${Uri.encode(text)}"
}

@HiltViewModel
class AppViewModel @Inject constructor(
    session: SessionRepository,
    private val notes: NotesRepository,
) : ViewModel() {
    val connection = session.connection
    suspend fun dailyPath(): String? = runCatching { notes.dailyPath() }.getOrNull()
}

@Composable
fun BrainNavHost(entry: Entry?, onEntryHandled: () -> Unit, vm: AppViewModel = hiltViewModel()) {
    val nav = rememberNavController()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val start = remember { if (connection == null) Routes.CONNECT else Routes.HOME }

    // Route an outside entry once the nav graph exists.
    LaunchedEffect(entry, connection) {
        val e = entry ?: return@LaunchedEffect
        when {
            e is Entry.Pair -> nav.navigate(Routes.connect(e.link)) { clearAll(nav) }
            connection == null -> nav.navigate(Routes.connect()) { clearAll(nav) }
            e is Entry.Capture -> nav.navigate(Routes.capture(e.text)) { launchSingleTop = true }
            e is Entry.Daily -> nav.navigate(Routes.DAILY) { launchSingleTop = true }
            e is Entry.Search -> nav.navigate(Routes.SEARCH) { launchSingleTop = true }
        }
        onEntryHandled()
    }

    // If this phone is disconnected from Settings, go back to pairing.
    LaunchedEffect(connection) {
        if (connection == null && nav.currentDestination?.route?.startsWith("connect") == false) {
            nav.navigate(Routes.connect()) { clearAll(nav) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        NavHost(navController = nav, startDestination = start) {
            composable(
                Routes.CONNECT,
                arguments = listOf(navArgument("link") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { back ->
                ConnectScreen(
                    onPaired = { nav.navigate(Routes.HOME) { clearAll(nav) } },
                    initialLink = back.arguments?.getString("link"),
                )
            }
            composable(Routes.HOME) {
                HomeScreen(
                    onOpenNote = { nav.navigate(Routes.note(it)) },
                    onSearch = { nav.navigate(Routes.SEARCH) },
                    onCapture = { nav.navigate(Routes.capture()) },
                    onSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpenDaily = { resolve ->
                        scope.launch {
                            val path = resolve()
                            if (path != null) nav.navigate(Routes.note(path))
                            else snackbar.showSnackbar("Couldn't open today's note. Check your connection.")
                        }
                    },
                )
            }
            composable(Routes.SEARCH) {
                SearchScreen(onBack = { nav.popOrHome() }, onOpenNote = { path, _ -> nav.navigate(Routes.note(path)) })
            }
            composable(Routes.NOTE, arguments = listOf(navArgument("path") { type = NavType.StringType })) {
                NoteScreen(onBack = { nav.popOrHome() }, onOpenNote = { nav.navigate(Routes.note(it)) })
            }
            composable(
                Routes.CAPTURE,
                arguments = listOf(navArgument("text") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { back ->
                CaptureScreen(
                    onClose = { message ->
                        nav.popOrHome()
                        if (message != null) scope.launch { snackbar.showSnackbar(message) }
                    },
                    initialText = back.arguments?.getString("text"),
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(onBack = { nav.popOrHome() }, onDisconnected = { nav.navigate(Routes.connect()) { clearAll(nav) } })
            }
            composable(Routes.DAILY) {
                DailyRedirect(
                    resolve = vm::dailyPath,
                    onResolved = { path -> nav.navigate(Routes.note(path)) { popUpTo(Routes.DAILY) { inclusive = true } } },
                    onFailed = {
                        nav.popOrHome()
                        scope.launch { snackbar.showSnackbar("Couldn't open today's note. Check your connection.") }
                    },
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
    }
}

@Composable
private fun DailyRedirect(resolve: suspend () -> String?, onResolved: (String) -> Unit, onFailed: () -> Unit) {
    LaunchedEffect(Unit) {
        val path = resolve()
        if (path != null) onResolved(path) else onFailed()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
        Text("Opening today's note", Modifier.padding(top = 72.dp))
    }
}

/** Back from a screen opened by a widget lands on Home rather than closing the app. */
private fun NavHostController.popOrHome() {
    if (previousBackStackEntry != null) popBackStack()
    else navigate(Routes.HOME) { clearAll(this@popOrHome) }
}

/** Start a fresh back stack, for example after pairing or disconnecting. */
private fun androidx.navigation.NavOptionsBuilder.clearAll(nav: NavHostController) {
    popUpTo(nav.graph.id) { inclusive = true }
}
