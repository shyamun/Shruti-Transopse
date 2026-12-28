package app.shruticall

import app.shruticall.data.ClassLink
import app.shruticall.data.Shruti
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassLinkTest {
    private val link = ClassLink("kxw-7mpd-rte", "shruti-call-1a2b3c", "Smt. Lakshmi & Co, ಲಕ್ಷ್ಮಿ", Shruti(1, false))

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
            "https://x.io/#c=ab&s=server&sa=1",
            "https://x.io/#c=kxw-7mpd-rte&s=https://evil.example/token&sa=1",
            "https://x.io/#c=kxw-7mpd-rte&s=server&sa=99",
            "https://x.io/#c=kxw-7mpd-rte&s=server",
            "#c=%zz&s=server&sa=1",
        ).forEach { assertNull(it, ClassLink.parse(it)) }
    }

    @Test
    fun `new codes are valid and different`() {
        val codes = List(200) { ClassLink.newCode() }
        assertEquals(200, codes.toSet().size)
        codes.forEach { assertTrue(it, Regex("[a-z2-9]{3}-[a-z2-9]{4}-[a-z2-9]{3}").matches(it)) }
    }
}
