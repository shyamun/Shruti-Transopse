package app.shruticall.data

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Everything a phone needs to join a class. The teacher shares it as a web link; the details sit
 * after the #, which browsers never send to the web server.
 */
data class ClassLink(
    /** Names the private room. */
    val code: String,
    /**
     * Unlocks the sound, the pictures and the messages. It travels only in the link, never to
     * LiveKit, so whoever has the link can join and nobody else can listen.
     */
    val key: String,
    /** The LiveKit token server ID that hands out entry passes. */
    val server: String,
    val teacher: String,
    val teacherSa: Shruti,
) {
    fun toUrl(page: String): String = page + "#" + listOf(
        "r" to code,
        "k" to key,
        "s" to server,
        "t" to teacher,
        "sa" to teacherSa.code.toString(),
    ).joinToString("&") { (name, value) -> name + "=" + URLEncoder.encode(value, "UTF-8") }

    companion object {
        private val CODE = Regex("[a-z0-9-]{6,40}")
        private val KEY = Regex("[A-Za-z0-9]{22}")
        private val SERVER = Regex("[A-Za-z0-9_-]{3,100}")
        private const val EASY_TO_READ = "abcdefghjkmnpqrstuvwxyz23456789"
        private const val LETTERS_AND_DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private val random = SecureRandom()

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
            val code = parts["r"]?.takeIf(CODE::matches) ?: return null
            val key = parts["k"]?.takeIf(KEY::matches) ?: return null
            val server = parts["s"]?.takeIf(SERVER::matches) ?: return null
            val sa = parts["sa"]?.toIntOrNull()?.let(Shruti::fromCode) ?: return null
            val teacher = parts["t"].orEmpty().trim().take(40).ifEmpty { "Your teacher" }
            return ClassLink(code, key, server, teacher, sa)
        }

        /** A fresh, unguessable room name such as "kxw-7mpd-rte". */
        fun newCode(): String = listOf(3, 4, 3).joinToString("-") { pick(it, EASY_TO_READ) }

        /** Letters and digits only, so no chat app cuts the link short. 22 of them hold 131 random bits. */
        fun newKey(): String = pick(22, LETTERS_AND_DIGITS)

        private fun pick(count: Int, from: String) = String(CharArray(count) { from[random.nextInt(from.length)] })
    }
}
