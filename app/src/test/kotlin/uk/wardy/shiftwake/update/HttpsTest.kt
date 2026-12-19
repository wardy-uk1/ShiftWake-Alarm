package uk.wardy.shiftwake.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL

class HttpsTest {
    private val api = setOf("api.github.com")
    private val apk = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

    private class Reply(val code: Int, val location: String? = null)

    private class Fake(val replies: (String) -> Reply) : ConnectionFactory {
        val opened = mutableListOf<String>()
        val disconnected = mutableListOf<String>()
        override fun open(url: URL, headers: Map<String, String>): HttpConn {
            opened += url.toString()
            val r = replies(url.toString())
            return object : HttpConn {
                override val responseCode get() = r.code
                override fun header(name: String) = if (name == "Location") r.location else null
                override val inputStream: InputStream get() = ByteArrayInputStream(ByteArray(0))
                override val errorStream: InputStream? get() = null
                override fun disconnect() { disconnected += url.toString() }
            }
        }
    }

    private fun refused(hosts: Set<String>, url: String, fake: Fake) =
        runCatching { openHttps(url, emptyMap(), hosts, fake) }.exceptionOrNull() is IOException

    @Test
    fun redirectToHttpRefused() {
        val fake = Fake { Reply(302, "http://github.com/x") }
        assertTrue(refused(apk, "https://github.com/a", fake))
        assertEquals(listOf("https://github.com/a"), fake.opened)
    }

    @Test
    fun redirectToOtherHostRefused() {
        val fake = Fake { Reply(302, "https://evil.example.com/x") }
        assertTrue(refused(apk, "https://github.com/a", fake))
        assertEquals(1, fake.opened.size)
        assertEquals(listOf("https://github.com/a"), fake.disconnected)
    }

    @Test
    fun initialUrlOnAnotherHostOrSchemeRefusedWithoutConnecting() {
        val fake = Fake { Reply(200) }
        assertTrue(refused(api, "https://github.com/a", fake))
        assertTrue(refused(api, "http://api.github.com/a", fake))
        assertTrue(fake.opened.isEmpty())
    }

    @Test
    fun tooManyRedirectsRefused() {
        val fake = Fake { Reply(302, "https://github.com/loop") }
        assertTrue(refused(apk, "https://github.com/a", fake))
        assertTrue(fake.opened.size <= 6)
    }

    @Test
    fun allowedRedirectFollowed() {
        val fake = Fake {
            if (it.startsWith("https://github.com")) Reply(302, "https://objects.githubusercontent.com/blob/1")
            else Reply(200)
        }
        val conn = openHttps("https://github.com/a", emptyMap(), apk, fake)
        assertEquals(200, conn.responseCode)
        assertEquals(listOf("https://github.com/a", "https://objects.githubusercontent.com/blob/1"), fake.opened)
    }

    @Test
    fun connectionIsClosedIfReadingTheStatusThrows() {
        val disconnected = mutableListOf<String>()
        val factory = ConnectionFactory { url, _ ->
            object : HttpConn {
                override val responseCode: Int get() = throw IOException("reset")
                override fun header(name: String): String? = null
                override val inputStream: InputStream get() = ByteArrayInputStream(ByteArray(0))
                override val errorStream: InputStream? get() = null
                override fun disconnect() { disconnected += url.toString() }
            }
        }
        assertTrue(runCatching { openHttps("https://api.github.com/a", emptyMap(), api, factory) }.exceptionOrNull() is IOException)
        assertEquals(listOf("https://api.github.com/a"), disconnected)
    }
}
