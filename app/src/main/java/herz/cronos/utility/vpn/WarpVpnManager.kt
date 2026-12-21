package herz.cronos.utility.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class WarpVpnStatus { Disconnected, Preparing, Connecting, Connected, Error }

data class WarpVpnState(
    val status: WarpVpnStatus = WarpVpnStatus.Disconnected,
    val detail: String = "Not connected",
    val endpoint: String? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val error: String? = null,
)

object WarpVpnManager {
    private val _state = MutableStateFlow(WarpVpnState())
    val state: StateFlow<WarpVpnState> = _state.asStateFlow()

    fun setPreparing(detail: String = "Registering with Cloudflare WARP…") {
        _state.value = WarpVpnState(status = WarpVpnStatus.Preparing, detail = detail)
    }

    fun setConnecting(detail: String = "Establishing WireGuard tunnel…", endpoint: String? = null) {
        _state.update { current ->
            current.copy(
                status = WarpVpnStatus.Connecting,
                detail = detail,
                endpoint = endpoint ?: current.endpoint,
                error = null,
            )
        }
    }

    fun setConnected(endpoint: String?, rxBytes: Long, txBytes: Long) {
        _state.update { current ->
            current.copy(
                status = WarpVpnStatus.Connected,
                detail = "Connected through Cloudflare WARP",
                endpoint = endpoint ?: current.endpoint,
                rxBytes = rxBytes,
                txBytes = txBytes,
                error = null,
            )
        }
    }

    fun setDisconnected() {
        _state.value = WarpVpnState()
    }

    fun setError(message: String) {
        _state.update { current ->
            current.copy(
                status = WarpVpnStatus.Error,
                detail = "Connection failed",
                error = message,
            )
        }
    }
}
