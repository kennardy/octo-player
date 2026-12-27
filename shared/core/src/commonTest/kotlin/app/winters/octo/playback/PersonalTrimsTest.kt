package app.winters.octo.playback

import app.winters.octo.subsonic.Credentials
import app.winters.octo.subsonic.SubsonicClient
import app.winters.octo.subsonic.TrackTrim
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient

class PersonalTrimsTest {
    @Test
    fun onlyActiveTrimsSurviveOfflineAndTheLastResetRemovesTheFile() = runTest {
        val folder = Files.createTempDirectory("personal-trims").toFile()
        val file = folder.resolve("trims.json")
        val store = PersonalTrims(file)
        val song = TrackTrim("song", "v1", 242000, 12000, 220000)
        assertEquals(208000L, song.length)
        assertEquals(12000L, song.source(0))
        assertEquals(208000L, song.local(240000))
        MockWebServer().use { server ->
            server.start()
            val client = SubsonicClient(server.url("/"), Credentials("listener", "test"), OkHttpClient())
            fun answer(payload: String) = server.enqueue(MockResponse.Builder().body(
                """{"subsonic-response":{"status":"ok","version":"1.16.1",$payload}}""").build())
            val original = """{"id":"song","fileRevision":"v1","durationMs":242000,"startMs":0,"endMs":242000}"""
            val active = """{"id":"song","fileRevision":"v1","durationMs":242000,"startMs":12000,"endMs":220000}"""
            store.restore()
            answer(""""trackTrims":{"entry":[],"reset":{}}""")
            store.refresh(client)
            answer(""""trackTrim":$original""")
            val untouched = client.trackTrim("song")
            answer(""""trackTrim":$original""")
            store.save(client, untouched)
            assertFalse(file.exists())
            answer(""""trackTrim":$active""")
            store.save(client, song)
            val otherDevice = PersonalTrims(file)
            otherDevice.restore()
            assertEquals(song, otherDevice["song"])
            answer(""""trackTrims":{"entry":[],"reset":{"song":"v1"}}""")
            assertEquals(listOf("song"), otherDevice.refresh(client))
            assertNull(otherDevice["song"])
            assertFalse(file.exists())
            answer(""""trackTrim":$active""")
            otherDevice.save(client, song)
            answer(""""trackTrim":$original""")
            otherDevice.save(client, untouched)
            assertFalse(file.exists())
        }
        folder.delete()
    }
}
