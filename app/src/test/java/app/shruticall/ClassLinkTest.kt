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
