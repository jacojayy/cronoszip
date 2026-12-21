package herz.cronos.utility.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class WarpVpnStatus { Disconnected, Preparing, Connecting, Connected, Error }

enum class WarpVpnMode(val label: String) {
    Warp("WARP VPN"),
    DnsOnly("DNS only · 1.1.1.1"),
}

data class WarpVpnState(
    val status: WarpVpnStatus = WarpVpnStatus.Disconnected,
    val mode: WarpVpnMode = WarpVpnMode.Warp,
    val detail: String = "Not connected",
    val endpoint: String? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val error: String? = null,
)

object WarpVpnManager {
    private val _state = MutableStateFlow(WarpVpnState())
    val state: StateFlow<WarpVpnState> = _state.asStateFlow()

    fun setMode(mode: WarpVpnMode) {
        _state.update { it.copy(mode = mode) }
    }

    fun setPreparing(
        detail: String = "Registering with Cloudflare WARP…",
        mode: WarpVpnMode = _state.value.mode,
    ) {
        _state.value = WarpVpnState(status = WarpVpnStatus.Preparing, detail = detail, mode = mode)
    }

    fun setConnecting(
        detail: String = "Establishing WireGuard tunnel…",
        endpoint: String? = null,
        mode: WarpVpnMode = _state.value.mode,
    ) {
        _state.update { current ->
            current.copy(
                status = WarpVpnStatus.Connecting,
                mode = mode,
                detail = detail,
                endpoint = endpoint ?: current.endpoint,
                error = null,
            )
        }
    }

    fun setConnected(
        endpoint: String?,
        rxBytes: Long,
        txBytes: Long,
        mode: WarpVpnMode = _state.value.mode,
    ) {
        _state.update { current ->
            current.copy(
                status = WarpVpnStatus.Connected,
                mode = mode,
                detail = if (mode == WarpVpnMode.DnsOnly) {
                    "DNS set to 1.1.1.1 · other traffic untouched"
                } else {
                    "Connected through Cloudflare WARP"
                },
                endpoint = endpoint ?: current.endpoint,
                rxBytes = rxBytes,
                txBytes = txBytes,
                error = null,
            )
        }
    }

    fun setDisconnected() {
        _state.value = WarpVpnState(mode = _state.value.mode)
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
