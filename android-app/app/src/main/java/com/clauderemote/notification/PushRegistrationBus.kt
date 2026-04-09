package com.clauderemote.notification

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class PushRegistrationState(
    val configured: Boolean = false,
    val token: String? = null
)

object PushRegistrationBus {
    private val _state = MutableStateFlow(PushRegistrationState())
    val state: StateFlow<PushRegistrationState> = _state

    fun update(configured: Boolean, token: String?) {
        _state.value = PushRegistrationState(
            configured = configured,
            token = token
        )
    }
}
