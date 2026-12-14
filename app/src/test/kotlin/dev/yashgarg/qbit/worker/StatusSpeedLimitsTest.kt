package dev.yashgarg.qbit.worker

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class StatusSpeedLimitsTest {
    @Test
    fun `indicator is shown only when enabled and server mode is active`() {
        assertEquals(
            "Speeds\nAlternate on",
            statusNotificationText("Speeds", true, true, "Alternate on"),
        )
        assertEquals("Speeds", statusNotificationText("Speeds", false, true, "Alternate on"))
        assertEquals("Speeds", statusNotificationText("Speeds", true, false, "Alternate on"))
        assertEquals("Speeds", statusNotificationText("Speeds", true, null, "Alternate on"))
    }

    @Test
    fun `failed or invalid mode read is reported without a false mode`() = runTest {
        val errors = mutableListOf<Exception>()
        val failure = IOException("offline")
        assertNull(readAlternativeSpeedMode({ throw failure }, errors::add))
        assertSame(failure, errors.single())
        assertNull(readAlternativeSpeedMode({ 2 }, errors::add))
        assertEquals(2, errors.size)
        assertEquals(true, readAlternativeSpeedMode({ 1 }, errors::add))
        assertEquals(false, readAlternativeSpeedMode({ 0 }, errors::add))
    }

    @Test
    fun `cancellation of a mode read is propagated`() = runTest {
        assertThrows(CancellationException::class.java) {
            kotlinx.coroutines.runBlocking {
                readAlternativeSpeedMode({ throw CancellationException() }, { throw it })
            }
        }
    }
}
