package ru.ramors.vpn.vpn

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
    ERROR,
}

data class CertPrompt(
    val host: String,
    val hash: String,
    val details: String,
    val reason: String,
    val decision: CompletableDeferred<Boolean>,
)

data class VpnSnapshot(
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val vpnIp: String = "",
    val server: String = "",
    val group: String = "",
    val username: String = "",
    val dnsServer: String = "",
    val tunnelMode: String = "OpenConnect",
    val cipher: String = "",
    val connectedAtMs: Long? = null,
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val lastError: String = "",
    val logs: List<String> = emptyList(),
    val certPrompt: CertPrompt? = null,
)

object VpnState {
    private val _snapshot = MutableStateFlow(VpnSnapshot())
    val snapshot: StateFlow<VpnSnapshot> = _snapshot.asStateFlow()

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun update(transform: (VpnSnapshot) -> VpnSnapshot) {
        _snapshot.update(transform)
    }

    fun log(line: String) {
        val clean = line.trim()
        if (clean.isEmpty()) return
        val entry = "[${synchronized(timeFmt) { timeFmt.format(Date()) }}] $clean"
        _snapshot.update { cur ->
            val next = (cur.logs + entry).takeLast(300)
            cur.copy(logs = next)
        }
    }

    fun clearLogs() {
        _snapshot.update { it.copy(logs = emptyList()) }
    }

    fun resolveCertPrompt(accepted: Boolean) {
        val prompt = _snapshot.value.certPrompt ?: return
        _snapshot.update { it.copy(certPrompt = null) }
        if (!prompt.decision.isCompleted) {
            prompt.decision.complete(accepted)
        }
    }
}
