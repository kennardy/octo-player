package app.winters.octo.desktop.server

import app.winters.octo.desktop.FakeServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ArtistCatalogTest {
    @Test
    fun popularIsPlayableWhileReleasesAndBiographyAreBlockedAndTheCacheBelongsToTheConnection() = runBlocking {
        FakeServer().use { server ->
            val gate = CountDownLatch(1)
            server.answerBy("getArtist") {
                gate.await(10, TimeUnit.SECONDS)
                server.ok(""""artist":{"id":"m","name":"Metro Boomin"}""")
            }
            server.answerBy("getArtistInfo2") {
                gate.await(10, TimeUnit.SECONDS)
                server.ok(""""artistInfo2":{"biography":"About"}""")
            }
            server.answer("getTopSongs", """"topSongs":{"song":[{"id":"s","title":"Like That"}]}""")
            val loader = server.connection(listOf("octoArtistProfile:1", "topSongsByArtistId:1")).artistCatalog
            val playable = CompletableDeferred<ArtistCatalog>()
            val job = launch {
                loader.load("m", "Metro Boomin") { if (!it.popular.isNullOrEmpty()) playable.complete(it) }
            }
            try {
                val first = withTimeout(5_000) { playable.await() }
                assertEquals("Like That", first.popular!!.single().title)
                assertNull(first.releases)
                assertNull(first.info)
                assertEquals("m", server.calls.first { it.url.pathSegments.last() == "getTopSongs" }.url.queryParameter("id"))
            } finally {
                gate.countDown()
            }
            job.join()
            assertEquals("About", loader.peek("m")?.info?.biography)
            val requests = server.calls.size
            loader.load("m", "Metro Boomin") { assertEquals("Metro Boomin", it.releases?.name) }
            assertEquals(requests, server.calls.size)
            assertNull(server.connection().artistCatalog.peek("m"))
        }
    }

    @Test
    fun aFailedDiscographyLeavesPopularVisibleAndCanBeRetried() = runBlocking {
        FakeServer().use { server ->
            server.fail("getArtist", 70, "Unavailable")
            server.answer("getTopSongs", """"topSongs":{"song":[{"id":"song"}]}""")
            val loader = server.connection().artistCatalog
            var latest = ArtistCatalog()
            loader.load("a", "Artist") { latest = it }
            assertTrue(!latest.loading && latest.error != null)
            assertEquals("song", latest.popular?.single()?.id)
            server.answer("getArtist", """"artist":{"id":"a","name":"Artist"}""")
            loader.load("a", "Artist") { latest = it }
            assertEquals("a", latest.releases?.id)
            assertNull(latest.error)
        }
    }
}
