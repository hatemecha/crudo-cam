package com.crudocam.app

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout

data class ScreenFlashUiState(
    val requestId: Long = 0,
    val active: Boolean = false,
)

class ScreenFlashToken internal constructor(val requestId: Long)

data class ScreenFlashRestoreResult(
    val restored: Boolean,
    val forced: Boolean,
    val warning: String?,
)

class ScreenFlashCancelledException(message: String) : CancellationException(message)

class ScreenFlashAcknowledgementException(message: String) : IllegalStateException(message)

class ScreenFlashCoordinator(
    private val uiAckTimeoutMs: Long = UI_ACK_TIMEOUT_MS,
) {
    private val ids = AtomicLong()
    private val _state = MutableStateFlow(ScreenFlashUiState())
    val state: StateFlow<ScreenFlashUiState> = _state.asStateFlow()
    private var ready = CompletableDeferred<Unit>()
    private var restored = CompletableDeferred<Unit>()

    suspend fun illuminate(): ScreenFlashToken {
        val id = ids.incrementAndGet()
        ready = CompletableDeferred()
        restored = CompletableDeferred()
        _state.value = ScreenFlashUiState(id, active = true)
        try {
            withTimeout(uiAckTimeoutMs) { ready.await() }
        } catch (timeout: TimeoutCancellationException) {
            _state.value = ScreenFlashUiState(id, active = false)
            throw ScreenFlashAcknowledgementException(
                "Timed out waiting for screen-flash illumination presentation",
            )
        }
        return ScreenFlashToken(id)
    }

    suspend fun restore(token: ScreenFlashToken): ScreenFlashRestoreResult {
        if (_state.value.requestId != token.requestId) {
            return ScreenFlashRestoreResult(
                restored = !_state.value.active,
                forced = true,
                warning = "Screen-flash restore token was superseded",
            )
        }
        _state.value = ScreenFlashUiState(token.requestId, active = false)
        return try {
            withTimeout(uiAckTimeoutMs) { restored.await() }
            ScreenFlashRestoreResult(restored = true, forced = false, warning = null)
        } catch (timeout: TimeoutCancellationException) {
            _state.value = ScreenFlashUiState(token.requestId, active = false)
            ScreenFlashRestoreResult(
                restored = false,
                forced = true,
                warning = "Timed out waiting for screen-flash restore presentation",
            )
        } catch (cancellation: CancellationException) {
            _state.value = ScreenFlashUiState(token.requestId, active = false)
            ScreenFlashRestoreResult(
                restored = false,
                forced = true,
                warning = cancellation.message ?: "Screen-flash restore was cancelled",
            )
        }
    }

    fun acknowledge(requestId: Long, active: Boolean) {
        if (_state.value.requestId != requestId) return
        if (active) ready.complete(Unit) else restored.complete(Unit)
    }

    fun forceRestore(): ScreenFlashRestoreResult {
        val current = _state.value
        _state.value = current.copy(active = false)
        ready.completeExceptionally(
            ScreenFlashCancelledException("Screen flash was restored before acquisition started"),
        )
        restored.complete(Unit)
        return ScreenFlashRestoreResult(
            restored = true,
            forced = true,
            warning = if (current.active) "Screen flash was force-restored" else null,
        )
    }

    private companion object {
        const val UI_ACK_TIMEOUT_MS = 1_500L
    }
}
