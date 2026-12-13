package dev.brain.feature.connect

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.brain.core.data.SessionRepository
import dev.brain.core.designsystem.BrainCard
import dev.brain.core.designsystem.BrandMark
import dev.brain.core.network.BrainApiException
import dev.brain.core.network.PairingLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class ConnectState(
    val url: String = "",
    val code: String = "",
    val deviceName: String = SessionRepository.defaultDeviceName(),
    val busy: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ConnectViewModel @Inject constructor(private val session: SessionRepository) : ViewModel() {
    private val _state = MutableStateFlow(ConnectState())
    val state = _state.asStateFlow()

    /** True once a key is stored. */
    val pairedFlow: StateFlow<Boolean> = session.connection
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, session.connection.value != null)

    fun onUrl(v: String) = _state.update { it.copy(url = v, error = null) }
    fun onCode(v: String) = _state.update { it.copy(code = v.filter(Char::isDigit).take(6), error = null) }
    fun onName(v: String) = _state.update { it.copy(deviceName = v.take(60), error = null) }

    /** A scanned or opened `brain://pair` link fills both fields and pairs right away. */
    fun onLink(raw: String) {
        val link = PairingLink.parse(raw)
        if (link == null) {
            _state.update { it.copy(error = "That QR code isn't a Brain pairing code. Open Settings › Devices and access › Pair a phone in the web app.") }
            return
        }
        _state.update { it.copy(url = link.serverUrl, code = link.code, error = null) }
        pair()
    }

    fun onError(message: String) = _state.update { it.copy(error = message) }

    fun pair() {
        val s = _state.value
        if (s.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                session.pair(s.url, s.code, s.deviceName.ifBlank { SessionRepository.defaultDeviceName() })
                _state.update { it.copy(busy = false) }
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, error = explain(e)) }
            }
        }
    }

    private fun explain(e: Exception): String = when {
        e is BrainApiException && e.code == "bad_code" -> "That code is wrong or has expired. Start pairing again in the web app."
        e is BrainApiException && e.code == "pair_locked" -> "Too many wrong codes. Start pairing again in the web app."
        e is BrainApiException -> e.message ?: "The brain refused the request."
        e is IllegalArgumentException -> e.message ?: "Check the address and code."
        e is IOException -> "Couldn't reach the brain. Check that Tailscale is on and the address is right."
        else -> e.message ?: "Something went wrong."
    }
}

@Composable
fun ConnectScreen(onPaired: () -> Unit, initialLink: String? = null, vm: ConnectViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val connection by vm.pairedFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(initialLink) { initialLink?.let(vm::onLink) }
    LaunchedEffect(connection) { if (connection) onPaired() }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        BrandMark(size = 48)
        Text("Connect to your brain", style = MaterialTheme.typography.headlineMedium)
        Text(
            "In the web app, open Settings › Devices and access › Pair a phone. Then scan the code, or type the address and the 6 digits. Your phone needs to be on your tailnet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { scan(context, vm::onLink, vm::onError) },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("Scan pairing code")
        }
        BrainCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Or enter it yourself", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = state.url, onValueChange = vm::onUrl, label = { Text("Brain address") },
                    placeholder = { Text("https://brain.your-tailnet.ts.net") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.code, onValueChange = vm::onCode, label = { Text("6-digit code") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.deviceName, onValueChange = vm::onName, label = { Text("Name for this phone") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = vm::pair,
                    enabled = !state.busy && state.url.isNotBlank() && state.code.length == 6,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Pair")
                }
            }
        }
        state.error?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Google's code scanner: no camera permission needed, runs in Play services. */
private fun scan(context: Context, onResult: (String) -> Unit, onError: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { b -> b.rawValue?.let(onResult) ?: onError("Couldn't read that code.") }
        .addOnFailureListener { onError("The scanner isn't available on this phone. Type the address and code instead.") }
}
