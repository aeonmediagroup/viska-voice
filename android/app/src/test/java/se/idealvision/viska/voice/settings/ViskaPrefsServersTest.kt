package se.idealvision.viska.voice.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Test
import se.idealvision.viska.voice.net.ServerConfig
import se.idealvision.viska.voice.session.SessionConfig

class ViskaPrefsServersTest {
    @Test fun deviceAndProgressiveDefaultsWithFakeSecretStore() {
        val (_, store) = stored()
        var key: String? = null
        val fake = object : SecretStore {
            override fun get() = key
            override fun set(value: String) { key = value }
            override fun clear() { key = null }
        }
        val prefs = ViskaPrefs(store, fake)
        assertEquals("device", prefs.engineMode)
        assertTrue(prefs.progressive)
        assertTrue(prefs.localProgressive)
        assertFalse(prefs.deviceFallbackAuto)
        assertTrue(prefs.cloudProofread)
        assertFalse(prefs.hasOllamaKey)
        assertEquals("kb-whisper-small-ggml-q5", prefs.localModelFor("sv"))
        assertEquals("whisper-small-ggml-q5", prefs.localModelFor("en"))
        assertEquals("whisper-small-ggml-q5", prefs.localModelFor("fr"))
        assertEquals("deepseek-v4.1-flash:1214", prefs.cloudProofreadModel)
        prefs.setOllamaKey("test-only")
        assertTrue(prefs.hasOllamaKey)
        assertEquals("test-only", prefs.sessionConfig().ollamaKey)
        prefs.clearOllamaKey()
        assertFalse(prefs.hasOllamaKey)
        prefs.addServer(ServerConfig("host", "https://host", "token"))
        assertEquals("server", prefs.engineMode)
        assertTrue(prefs.sessionConfig().progressive)
        prefs.engineMode = "device"
        assertEquals("device", prefs.engineMode)
    }

    @Test fun sessionConfigDefaultModelIsTheSharedDefault() {
        assertEquals(ViskaPrefs.DEFAULT_CLOUD_PROOFREAD_MODEL, SessionConfig(server = null).cloudProofreadModel)
    }

    @Test fun oldProofreadDefaultsMigrateToTheCurrentOne() {
        for (old in listOf("deepseek-v4.1-flash:1017", "deepseek-v4.1-flash", "kimi-k3")) {
            val (values, store) = stored()
            values["cloud_proofread_model"] = old
            val prefs = ViskaPrefs(store)
            assertEquals("deepseek-v4.1-flash:1214", prefs.cloudProofreadModel)
            assertEquals("deepseek-v4.1-flash:1214", values["cloud_proofread_model"])
            assertEquals("deepseek-v4.1-flash:1214", prefs.sessionConfig().cloudProofreadModel)
        }
    }

    @Test fun ownProofreadModelIsLeftAlone() {
        for (own in listOf("gpt-oss:120b", "deepseek-v4.1-flash:2000", "deepseek-v4.1-flash-x", "kimi-k3.1-pro")) {
            val (values, store) = stored()
            values["cloud_proofread_model"] = own
            val prefs = ViskaPrefs(store)
            assertEquals(own, prefs.cloudProofreadModel)
            assertEquals(own, values["cloud_proofread_model"])
        }
    }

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
                ServerConfig("Hem", "wss://pc.example.ts.net"),
                ServerConfig("Reserv", "wss://b.example.ts.net"),
            ),
            ViskaPrefs.decodeServers(legacy),
        )
    }

    @Test fun roundTrip() {
        val l = listOf(ServerConfig("A", "wss://a", "secret"))
        assertEquals(l, ViskaPrefs.decodeServers(ViskaPrefs.encodeServers(l)))
        assertTrue(ViskaPrefs.encodeServers(l).contains("\"token\""))
        assertTrue(!ViskaPrefs.encodeServers(l).contains("enabled"))
    }
    /** In-memory SharedPreferences for unit tests without an Android runtime. */
    private fun stored(): Pair<MutableMap<String, Any>, SharedPreferences> {
        val values = mutableMapOf<String, Any>()
        return values to mapPreferences(values)
    }

    @Test fun migratesGlobalTokenToEmptyTokensNormalizesAddressesAndIsIdempotent() {
        val (values, store) = stored()
        values["token"] = "global-secret"
        values["servers"] = """[{"label":"A","url":"WSS://A.example/v1/dictate","enabled":false},
            {"label":"B","url":"min.ts.net/","token":"own-secret","enabled":true},
            {"label":"C","url":"ftp://bad","enabled":true}]"""
        val prefs = ViskaPrefs(store)
        assertEquals(1, prefs.activeServerIndex)
        assertEquals(ServerConfig("A", "https://A.example", "global-secret"), prefs.servers[0])
        assertEquals(ServerConfig("B", "https://min.ts.net", "own-secret"), prefs.activeServer)
        assertEquals(ServerConfig("C", "ftp://bad", "global-secret"), prefs.servers[2])
        assertFalse(values.containsKey("token"))
        assertEquals(2, values["servers_schema"])
        val saved = values["servers"]
        assertFalse((saved as String).contains("enabled"))
        assertEquals(prefs.servers, ViskaPrefs(store).servers)
        assertEquals(saved, values["servers"])
        assertEquals(1, ViskaPrefs(store).activeServerIndex)
    }

    @Test fun activeClampingRemovalAndSingleServer() {
        val (_, store) = stored()
        val prefs = ViskaPrefs(store)
        assertEquals(-1, prefs.activeServerIndex)
        assertEquals(null, prefs.activeServer)
        assertEquals(0, prefs.addServer(ServerConfig("A", "https://a", "a")))
        prefs.activeServerIndex = 99
        assertEquals(0, prefs.activeServerIndex)
        assertEquals(1, prefs.addServer(ServerConfig("B", "https://b", "b")))
        prefs.addServer(ServerConfig("C", "https://c", "c"))
        prefs.setActive(2)
        prefs.removeServer(0)
        assertEquals(1, prefs.activeServerIndex)
        assertEquals("C", prefs.activeServer?.label)
        prefs.updateServer(1, prefs.activeServer!!.copy(token = "updated"))
        assertEquals("updated", prefs.sessionConfig().server?.token)
        prefs.removeServer(1)
        assertEquals(0, prefs.activeServerIndex)
        assertEquals("B", prefs.activeServer?.label)
        prefs.setActive(-1)
        assertEquals(0, prefs.activeServerIndex)
        prefs.removeServer(0)
        assertEquals(-1, prefs.activeServerIndex)
        assertEquals(null, prefs.activeServer)
    }

    @Test fun removingActiveSelectsFirstRemainingServer() {
        val (_, store) = stored()
        val prefs = ViskaPrefs(store)
        prefs.saveServers(listOf(ServerConfig("A", "a"), ServerConfig("B", "b"), ServerConfig("C", "c")))
        prefs.setActive(1)
        prefs.removeServer(1)
        assertEquals(0, prefs.activeServerIndex)
        assertEquals("A", prefs.activeServer?.label)
    }

    @Test fun serversSavedBeforeThePinFieldLoadWithEmptyPin() {
        val old = """[{"label":"A","url":"https://a.example","token":"t"}]"""
        assertEquals(listOf(ServerConfig("A", "https://a.example", "t", "")), ViskaPrefs.decodeServers(old))
        val (values, store) = stored()
        values["servers"] = old
        values["servers_schema"] = 2
        assertEquals("", ViskaPrefs(store).servers.single().pin)
    }

    @Test fun pinSurvivesSaveLoadAndAddressChange() {
        val pin = "cert-sha256:" + "A".repeat(43)
        val l = listOf(ServerConfig("A", "https://192.168.1.20:8766", "secret", pin))
        assertEquals(l, ViskaPrefs.decodeServers(ViskaPrefs.encodeServers(l)))
        // Address edit in the settings card: copy(url = …) keeps token and pin.
        val moved = l[0].copy(url = "https://192.168.1.77:8766")
        assertEquals("secret", moved.token)
        assertEquals(pin, moved.pin)
        assertFalse(moved.toString().contains("secret"))
    }

    @Test fun serverFallbackListsTheOtherServersInOrderAfterTheActiveOne() {
        val (_, store) = stored()
        val prefs = ViskaPrefs(store)
        assertTrue(prefs.serverFallback)
        prefs.saveServers(listOf(
            ServerConfig("A", "https://a", "ta"), ServerConfig("B", "https://b", "tb"),
            ServerConfig("NoToken", "https://n", ""), ServerConfig("C", "https://c", "tc"),
            ServerConfig("NoUrl", "", "tx"),
        ))
        prefs.setActive(1)
        val cfg = prefs.sessionConfig()
        assertEquals("B", cfg.server?.label)
        assertEquals(listOf("A", "C"), cfg.fallbackServers.map { it.label })
        prefs.serverFallback = false
        assertTrue(prefs.sessionConfig().fallbackServers.isEmpty())
        assertEquals("B", prefs.sessionConfig().server?.label)
        prefs.serverFallback = true
        prefs.saveServers(listOf(ServerConfig("Only", "https://o", "to")))
        assertTrue(prefs.sessionConfig().fallbackServers.isEmpty())
    }

    @Test fun recentSegmentSettingsHaveDefaultsAndTheLimitIsClamped() {
        val (_, store) = stored()
        val prefs = ViskaPrefs(store)
        // Listed by default, but nothing is stored on the phone unless the user turns it on.
        assertTrue(prefs.recentSegmentsEnabled)
        assertFalse(prefs.recentSegmentsPersist)
        assertEquals(5, prefs.recentSegmentsLimit)
        prefs.recentSegmentsLimit = 0
        assertEquals(1, prefs.recentSegmentsLimit)
        prefs.recentSegmentsLimit = 500
        assertEquals(50, prefs.recentSegmentsLimit)
        prefs.recentSegmentsLimit = 12
        assertEquals(12, prefs.recentSegmentsLimit)
        prefs.recentSegmentsPersist = true
        assertTrue(prefs.recentSegmentsPersist)
        prefs.recentSegmentsEnabled = false
        assertFalse(prefs.recentSegmentsEnabled)
    }
}

/** A [SharedPreferences] backed by [values]. */
internal fun mapPreferences(values: MutableMap<String, Any>): SharedPreferences {
    val editor = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
        when (method.name) {
            "putString", "putInt", "putFloat", "putBoolean", "putLong" -> {
                if (args!![1] == null) values.remove(args[0] as String) else values[args[0] as String] = args[1]
                proxy
            }
            "remove" -> { values.remove(args!![0] as String); proxy }
            "clear" -> { values.clear(); proxy }
            "commit" -> true
            "apply" -> null
            else -> error("Unexpected editor call ${method.name}")
        }
    } as SharedPreferences.Editor
    val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
        when (method.name) {
            "getString", "getInt", "getFloat", "getBoolean", "getLong" -> values[args!![0] as String] ?: args[1]
            "contains" -> values.containsKey(args!![0])
            "getAll" -> values.toMap()
            "edit" -> editor
            else -> error("Unexpected preference call ${method.name}")
        }
    } as SharedPreferences
    return prefs
}
