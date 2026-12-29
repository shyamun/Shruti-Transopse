package app.shruticall.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Someone's Google sign-in at one class server. */
data class Account(
    /** The class server's address, such as 140-238-1-2.sslip.io. */
    val server: String,
    /** Shows that server who this is. It's worth nothing anywhere else. */
    val session: String,
    val email: String,
    val name: String,
    /** Runs the server, and decides who can teach there. */
    val owner: Boolean,
)

/** Where this phone is signed in. It's saved, so that signing in once is enough. */
class Accounts private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("accounts", Context.MODE_PRIVATE)
    private val current = MutableStateFlow(load())
    val all: StateFlow<List<Account>> = current.asStateFlow()

    fun at(server: String): Account? = current.value.find { it.server == server }

    fun add(account: Account) = save(current.value.filter { it.server != account.server } + account)

    fun remove(account: Account) = save(current.value - account)

    private fun load(): List<Account> {
        val saved = JSONArray(prefs.getString("accounts", "[]"))
        return List(saved.length()) {
            val one = saved.getJSONObject(it)
            Account(one.getString("server"), one.getString("session"), one.getString("email"), one.getString("name"), one.getBoolean("owner"))
        }
    }

    private fun save(accounts: List<Account>) {
        current.value = accounts
        val list = JSONArray()
        accounts.forEach {
            list.put(
                JSONObject()
                    .put("server", it.server)
                    .put("session", it.session)
                    .put("email", it.email)
                    .put("name", it.name)
                    .put("owner", it.owner),
            )
        }
        prefs.edit().putString("accounts", list.toString()).apply()
    }

    companion object {
        @Volatile
        private var only: Accounts? = null

        fun of(context: Context): Accounts = only ?: synchronized(this) { only ?: Accounts(context).also { only = it } }
    }
}
