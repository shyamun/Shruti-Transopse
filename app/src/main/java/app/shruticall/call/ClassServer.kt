package app.shruticall.call

import android.util.Log
import app.shruticall.data.Account
import app.shruticall.data.Accounts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A class server said no. */
class RefusedException(
    /** Its reason, such as "full". The server folder of this repo has the list. */
    val why: String,
) : Exception(why)

/**
 * Talks to a class server of someone's own: the server folder of this repo, running on a computer
 * somewhere. It checks Google sign-ins and lets people into classes, but never gets a class key.
 *
 * Every function throws [RefusedException] if the server says no, and [IOException] if it can't be reached.
 */
class ClassServer(private val address: String, private val session: String? = null) {

    /** What Google has to know to make a sign-in for this server. */
    suspend fun googleClientId(): String =
        ask("GET", "/about").optString("google_client_id").ifEmpty { throw RefusedException(NOT_A_CLASS_SERVER) }

    suspend fun signIn(idToken: String, salt: String): Account {
        val person = ask("POST", "/signin", JSONObject().put("id_token", idToken).put("salt", salt))
        return Account(
            server = address,
            session = person.getString("session"),
            email = person.getString("email"),
            name = person.getString("name"),
            owner = person.getBoolean("owner"),
        )
    }

    suspend fun signOut() {
        ask("POST", "/signout", JSONObject())
    }

    /** Deletes everything the server knows about this person, and ends their classes. */
    suspend fun deleteAccount() {
        ask("POST", "/forget", JSONObject())
    }

    suspend fun pass(room: String, identity: String): Pass {
        val pass = ask("POST", "/pass", JSONObject().put("room_name", room).put("participant_identity", identity))
        return Pass(pass.getString("server_url"), pass.getString("participant_token"))
    }

    /** Lets students join these classes. Refused as "not_a_teacher" if this person can't teach here. */
    suspend fun open(rooms: List<String>) {
        ask("POST", "/open", JSONObject().put("rooms", JSONArray(rooms)))
    }

    /** Ends a class for good. */
    suspend fun close(room: String) {
        ask("POST", "/close", JSONObject().put("room_name", room))
    }

    // Only for the server's owner. Each gives back the whole list of teachers.

    suspend fun teachers(): List<String> = ask("GET", "/teachers").teachers()

    suspend fun addTeacher(email: String): List<String> = ask("POST", "/teachers", JSONObject().put("email", email)).teachers()

    suspend fun removeTeacher(email: String): List<String> = ask("POST", "/teachers/remove", JSONObject().put("email", email)).teachers()

    private fun JSONObject.teachers(): List<String> = getJSONArray("teachers").let { list -> List(list.length(), list::getString) }

    private suspend fun ask(method: String, path: String, body: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        val connection = URL("https://$address$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            if (session != null) connection.setRequestProperty("Authorization", "Bearer $session")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val fine = connection.responseCode == HttpURLConnection.HTTP_OK
            val text = (if (fine) connection.inputStream else connection.errorStream)?.use { it.reader().readText() }.orEmpty()
            val answer = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw RefusedException(NOT_A_CLASS_SERVER)
            }
            if (fine) answer else throw RefusedException(answer.optString("error"))
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val NOT_A_CLASS_SERVER = "not_a_class_server"
        const val SIGNED_OUT = "signed_out"
    }
}

/** For what the server should hear, but nobody waits for. */
private val background = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** Tells the class server something. If it doesn't arrive, no harm is done. */
fun Accounts.tell(account: Account, news: suspend ClassServer.() -> Unit) {
    background.launch {
        try {
            ask(account, news)
        } catch (e: RefusedException) {
            Log.w("ClassServer", "The class server didn't want to know", e)
        } catch (e: IOException) {
            Log.w("ClassServer", "The class server wasn't told", e)
        }
    }
}

/** Asks the class server something in the name of [account], and forgets the account if the server has too. */
suspend fun <T> Accounts.ask(account: Account, question: suspend ClassServer.() -> T): T = try {
    ClassServer(account.server, account.session).question()
} catch (e: RefusedException) {
    if (e.why == ClassServer.SIGNED_OUT) remove(account)
    throw e
}
