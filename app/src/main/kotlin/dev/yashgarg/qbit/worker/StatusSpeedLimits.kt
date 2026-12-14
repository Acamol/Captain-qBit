package dev.yashgarg.qbit.worker

import kotlin.coroutines.cancellation.CancellationException

internal suspend fun readAlternativeSpeedMode(
    read: suspend () -> Int,
    onError: (Exception) -> Unit,
): Boolean? =
    try {
        when (val mode = read()) {
            0 -> false
            1 -> true
            else -> error("Invalid speed limits mode: $mode")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e)
        null
    }

internal fun statusNotificationText(
    speeds: String,
    indicatorEnabled: Boolean,
    altSpeed: Boolean?,
    indicator: String,
): String = if (indicatorEnabled && altSpeed == true) "$speeds\n$indicator" else speeds
