package app.shruticall.data

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Everything a phone needs to join a class. The teacher shares it as a web link; the details sit
 * after the #, which browsers never send to the web server.
 */
data class ClassLink(
    /** Names the private room. Anyone who has it can join, so treat it like a Meet link. */
    val code: String,
    /** The LiveKit token server ID that hands out entry passes. */
    val server: String,
    val teacher: String,
    val teacherSa: Shruti,
) {
    fun toUrl(page: String): String = page + "#" + listOf(
        "c" to code,
        "s" to server,
        "t" to teacher,
        "sa" to teacherSa.code.toString(),
    ).joinToString("&") { (key, value) -> key + "=" + URLEncoder.encode(value, "UTF-8") }

    companion object {
        private val CODE = Regex("[a-z0-9-]{6,40}")
        private val SERVER = Regex("[A-Za-z0-9_-]{3,100}")
        private const val LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"

        fun isServerId(text: String): Boolean = SERVER.matches(text)

        /** Finds a class link anywhere in [text], such as a whole pasted WhatsApp message. */
        fun parse(text: String): ClassLink? = text.split(Regex("\\s+")).firstNotNullOfOrNull(::parseWord)

        private fun parseWord(word: String): ClassLink? {
            val details = word.substringAfter('#', word.substringAfter('?', ""))
            if (details.isEmpty()) return null
            val parts = details.split('&').mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq < 1) return@mapNotNull null
                val value = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrNull()
                value?.let { part.substring(0, eq) to it }
            }.toMap()
            val code = parts["c"]?.takeIf(CODE::matches) ?: return null
            val server = parts["s"]?.takeIf(SERVER::matches) ?: return null
            val sa = parts["sa"]?.toIntOrNull()?.let(Shruti::fromCode) ?: return null
            val teacher = parts["t"].orEmpty().trim().take(40).ifEmpty { "Your teacher" }
            return ClassLink(code, server, teacher, sa)
        }

        /** A fresh, unguessable room name such as "kxw-7mpd-rte". */
        fun newCode(random: SecureRandom = SecureRandom()): String {
            fun letters(n: Int) = String(CharArray(n) { LETTERS[random.nextInt(LETTERS.length)] })
            return "${letters(3)}-${letters(4)}-${letters(3)}"
        }
    }
}
