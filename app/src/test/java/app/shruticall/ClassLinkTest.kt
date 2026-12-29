package app.shruticall

import app.shruticall.data.ClassLink
import app.shruticall.data.Shruti
import app.shruticall.data.Student
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassLinkTest {
    private val key = "Ab3dEf6hIj9kLm2nOp5qRs"
    private val link = ClassLink("kxw-7mpd-rte", key, "shruti-call-1a2b3c", "Smt. Lakshmi & Co, ಲಕ್ಷ್ಮಿ", Shruti(1, false))

    @Test
    fun `survives the trip through a link`() {
        assertEquals(link, ClassLink.parse(link.toUrl("https://example.github.io/shruti-call/")))
        assertEquals(link, ClassLink.parse(link.toUrl("")))
    }

    @Test
    fun `can name a class server of someone's own`() {
        val own = link.copy(server = "140-238-1-2.sslip.io")
        assertEquals(own, ClassLink.parse(own.toUrl("https://example.github.io/shruti-call/")))
        assertEquals(own, ClassLink.parse(own.toUrl("")))
    }

    @Test
    fun `knows an address from an ID`() {
        listOf("140-238-1-2.sslip.io", "music.example.org", "a.xn--p1ai", "x.co").forEach {
            assertTrue(it, ClassLink.isAddress(it) && !ClassLink.isCloudId(it))
        }
        listOf("shruti-call-1a2b3c", "Server_1").forEach { assertTrue(it, ClassLink.isCloudId(it) && !ClassLink.isAddress(it)) }
        listOf(
            "", "a", "localhost:80", "192.168.1.1", "10.0.0.1", ".sslip.io", "a..io", "a.io.", "-a.io", "a-.io", "a.io:443", "a.io/x",
            "a.io?x", "me@a.io", "a b.io", "A.IO", "ಲಕ್ಷ್ಮಿ.io", "a.i", "${"a".repeat(98)}.io",
        ).forEach { assertTrue(it, !ClassLink.isAddress(it) && !ClassLink.isCloudId(it)) }
    }

    @Test
    fun `finds the address in whatever was copied`() {
        listOf("music.example.org", " Music.Example.org\n", "https://music.example.org", "https://music.example.org/", "https://music.example.org/about?x=1").forEach {
            assertEquals(it, "music.example.org", ClassLink.toAddress(it))
        }
    }

    @Test
    fun `still opens if it was sent long ago`() {
        // Written out here, because students keep their link for years. If this fails, those links have stopped working.
        val sent = "https://example.github.io/shruti-call/#r=kxw-7mpd-rte&k=Ab3dEf6hIj9kLm2nOp5qRs&s=shruti-call-1a2b3c" +
            "&t=Smt.+Lakshmi+%26+Co%2C+%E0%B2%B2%E0%B2%95%E0%B3%8D%E0%B2%B7%E0%B3%8D%E0%B2%AE%E0%B2%BF&sa=1"
        assertEquals(link, ClassLink.parse(sent))
    }

    @Test
    fun `is found inside a whole message`() {
        val message = "Namaste!\nJoin my music class: ${link.toUrl("https://example.github.io/shruti-call/")}\nSee you at 5"
        assertEquals(link, ClassLink.parse(message))
    }

    @Test
    fun `opens from the app's own address too`() {
        val details = link.toUrl("").removePrefix("#")
        assertEquals(link, ClassLink.parse("shruticall://join?$details"))
    }

    @Test
    fun `rejects anything that is not a class link`() {
        listOf(
            "",
            "hello",
            "https://meet.google.com/abc-defg-hij",
            "https://x.io/#r=ab&k=$key&s=server&sa=1",
            "https://x.io/#r=kxw-7mpd-rte&k=$key&s=https://evil.example/token&sa=1",
            "https://x.io/#r=kxw-7mpd-rte&k=$key&s=evil.example/token&sa=1",
            "https://x.io/#r=kxw-7mpd-rte&k=$key&s=me@evil.example&sa=1",
            "https://x.io/#r=kxw-7mpd-rte&k=$key&s=server&sa=99",
            "https://x.io/#r=kxw-7mpd-rte&k=$key&s=server",
            "#r=%zz&k=$key&s=server&sa=1",
        ).forEach { assertNull(it, ClassLink.parse(it)) }
    }

    @Test
    fun `never opens a class without its key`() {
        val url = link.toUrl("https://x.io/")
        assertNull(ClassLink.parse(url.replace("&k=$key", "")))
        assertNull(ClassLink.parse(url.replace(key, "")))
        assertNull(ClassLink.parse(url.replace(key, key.dropLast(1))))
    }

    @Test
    fun `new students get their own room and key`() {
        val students = List(200) { Student("Ananya") }
        assertEquals(200, students.map { it.code }.toSet().size)
        assertEquals(200, students.map { it.key }.toSet().size)
        students.forEach {
            assertTrue(it.code, Regex("[a-z2-9]{3}-[a-z2-9]{4}-[a-z2-9]{3}").matches(it.code))
            val link = ClassLink(it.code, it.key, "server", "Lakshmi", Shruti(0, false))
            assertEquals(link, ClassLink.parse(link.toUrl("https://x.io/")))
        }
    }
}
