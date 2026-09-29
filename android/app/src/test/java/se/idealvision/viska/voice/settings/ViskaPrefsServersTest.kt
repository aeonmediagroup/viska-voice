package se.idealvision.viska.voice.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.idealvision.viska.voice.net.ServerConfig

class ViskaPrefsServersTest {
    @Test fun publicBuildHasNoDefaultServers() {
        assertTrue(ViskaPrefs.DEFAULT_SERVERS.isEmpty())
        assertTrue(ViskaPrefs.decodeServers(null).isEmpty())
    }

    /** Servers saved by 0.3.x use the same JSON shape and must survive the upgrade. */
    @Test fun savedServersFromEarlierVersionsAreKept() {
        val legacy = """[{"label":"Hem","url":"wss://pc.example.ts.net","enabled":true},""" +
            """{"label":"Reserv","url":"wss://b.example.ts.net","enabled":false}]"""
        assertEquals(
            listOf(
                ServerConfig("Hem", "wss://pc.example.ts.net", true),
                ServerConfig("Reserv", "wss://b.example.ts.net", false),
            ),
            ViskaPrefs.decodeServers(legacy),
        )
    }

    @Test fun roundTrip() {
        val l = listOf(ServerConfig("A", "wss://a", true))
        assertEquals(l, ViskaPrefs.decodeServers(ViskaPrefs.encodeServers(l)))
    }
}
