package app.winters.octo.subsonic

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GlobalPlaysTest {
    private val server = MockWebServer()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun client() = SubsonicClient(server.url("/"), Credentials("winters", "secret"), OkHttpClient())

    private fun answer(body: String) = server.enqueue(MockResponse.Builder().body(body).build())

    private fun ok(inner: String) = """{"subsonic-response":{"status":"ok","version":"1.16.1","type":"octo","openSubsonic":true,$inner}}"""

    @Test
    fun parsesGlobalPlayCountOnSong() = runTest {
        answer(
            ok(
                """"album":{"id":"a1","name":"OK Computer","song":[
                    {"id":"s1","title":"Karma Police","artist":"Radiohead","playCount":12,"globalPlayCount":653000000},
                    {"id":"s2","title":"Fitter Happier","artist":"Radiohead"}
                ]}""",
            ),
        )
        val album = client().album("a1")
        assertEquals(653_000_000L, album.song[0].globalPlayCount)
        assertEquals(12L, album.song[0].playCount)
        assertNull(album.song[1].globalPlayCount)
    }

    @Test
    fun postsJsonBodyAndParsesGlobalPlayCountsResult() = runTest {
        answer(
            ok(
                """"globalPlayCounts":{"pending":true,"entry":[
                    {"id":"s1","globalPlayCount":2400000000},
                    {"id":"s2","globalPlayCount":0},
                    {"id":"s3","globalPlayCount":null},
                    {"id":"","globalPlayCount":500},
                    {"id":"s4","globalPlayCount":363000}
                ]}""",
            ),
        )
        val result = client().getGlobalPlayCounts(
            items = listOf(
                GlobalPlayCountItem(id = "s1", artist = "Radiohead", title = "Creep", album = "Pablo Honey"),
                GlobalPlayCountItem(id = "s4", artist = "Radiohead", title = "Lull", album = "OK Computer"),
            ),
            scope = "artist",
        )

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/rest/getGlobalPlayCounts", request.url.encodedPath)
        assertEquals("winters", request.url.queryParameter("u"))
        assertEquals("json", request.url.queryParameter("f"))

        val bodyJson = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("artist", bodyJson["scope"]?.jsonPrimitive?.content)
        val sentItems = bodyJson["items"]!!.jsonArray
        assertEquals(2, sentItems.size)
        assertEquals("s1", sentItems[0].jsonObject["id"]?.jsonPrimitive?.content)
        assertEquals("Radiohead", sentItems[0].jsonObject["artist"]?.jsonPrimitive?.content)
        assertEquals("Creep", sentItems[0].jsonObject["title"]?.jsonPrimitive?.content)
        assertEquals("Pablo Honey", sentItems[0].jsonObject["album"]?.jsonPrimitive?.content)

        assertTrue(result.pending)
        assertEquals(mapOf("s1" to 2_400_000_000L, "s4" to 363_000L), result.counts)
    }

    @Test
    fun capsItemsAtOneHundredAndShortCircuitsEmpty() = runTest {
        val empty = client().getGlobalPlayCounts(emptyList(), scope = "list")
        assertFalse(empty.pending)
        assertTrue(empty.counts.isEmpty())
        assertEquals(0, server.requestCount)

        answer(ok(""""globalPlayCounts":{"pending":false,"entry":[{"id":"s0","globalPlayCount":842}]}"""))
        val many = (0 until 125).map { GlobalPlayCountItem(id = "s$it", artist = "A", title = "T$it") }
        val result = client().getGlobalPlayCounts(many, scope = "album")

        val request = server.takeRequest()
        val bodyJson = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals(100, bodyJson["items"]!!.jsonArray.size)
        assertFalse(result.pending)
        assertEquals(mapOf("s0" to 842L), result.counts)
    }
}
