package dev.yashgarg.qbit.data.preferences

import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.data.models.ServerViewPrefs
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AppPreferencesSerializerTest {

    /**
     * An install from before 1.0.0 stored the now-removed global filter/sort keys. Decoding must
     * ignore them rather than throw CorruptionException — which would wipe every saved preference
     * (active server, theme, category colours, …).
     */
    @Test
    fun `decodes prefs that still carry the removed legacy keys`() = runTest {
        val legacyJson =
            """
            {
              "addTorrentCategory": "linux",
              "sortOptionName": "SIZE",
              "sortDirectionAsc": false,
              "filterStateName": "DOWNLOADING",
              "filterCategory": "distros",
              "filterTracker": "https://tracker.example",
              "filterTags": ["hd"],
              "filterUntagged": true,
              "activeServerId": 3,
              "themeMode": 1,
              "lastSeenVersionCode": 7
            }
            """
                .trimIndent()

        val prefs = AppPreferencesSerializer.readFrom(legacyJson.byteInputStream())

        // Kept fields survive; the removed keys are silently dropped (no crash).
        assertEquals("linux", prefs.addTorrentCategory)
        assertEquals(3, prefs.activeServerId)
        assertEquals(1, prefs.themeMode)
        assertEquals(7, prefs.lastSeenVersionCode)
        // Fields added after this install's prefs were written fall back to their defaults.
        assertEquals(5_000L, prefs.statusRefreshIntervalMs)
        assertEquals(5_000L, prefs.eventPollIntervalMs)
        assertEquals(5_000L, prefs.syncIntervalMs)
        assertEquals(true, prefs.compactTorrentList)
        assertEquals(true, prefs.showServerOverview)
        assertEquals(true, prefs.showAltSpeedInStatusNotification)
        assertEquals(setOf("CATEGORY", "TAGS", "REMAINING", "ETA"), prefs.torrentCardDetails)
    }

    /** The configurable poll intervals round-trip like any other preference. */
    @Test
    fun `round-trips custom poll intervals`() = runTest {
        val original =
            AppPreferences(
                statusRefreshIntervalMs = 60_000L,
                eventPollIntervalMs = 10_000L,
                syncIntervalMs = 30_000L,
            )

        val out = ByteArrayOutputStream()
        AppPreferencesSerializer.writeTo(original, out)
        val restored = AppPreferencesSerializer.readFrom(out.toByteArray().inputStream())

        assertEquals(original, restored)
    }

    /** A written prefs file reads back equal and no longer carries the removed keys. */
    @Test
    fun `round-trips current prefs without the legacy keys`() = runTest {
        val original =
            AppPreferences(
                activeServerId = 5,
                serverViewPrefs = mapOf(5 to ServerViewPrefs(sortOptionName = "RATIO")),
                themeMode = 2,
                compactTorrentList = false,
                showServerOverview = false,
                showAltSpeedInStatusNotification = false,
                torrentCardDetails = setOf("RATIO", "TRACKER"),
            )

        val out = ByteArrayOutputStream()
        AppPreferencesSerializer.writeTo(original, out)
        val restored = AppPreferencesSerializer.readFrom(out.toByteArray().inputStream())

        assertEquals(original, restored)
    }
}
