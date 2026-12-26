package dev.yashgarg.qbit

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** Prevents entry points from using startup settings before they have been applied. */
class StartupGate {
    private val _ready = MutableStateFlow(false)
    val ready = _ready.asStateFlow()

    suspend fun awaitReady() {
        ready.first { it }
    }

    internal suspend fun <T> initialize(load: suspend () -> T, apply: (T) -> Unit) {
        check(!_ready.value) { "Startup has already completed" }
        val settings = load()
        apply(settings)
        _ready.value = true
    }
}
