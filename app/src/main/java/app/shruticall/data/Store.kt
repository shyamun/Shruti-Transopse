package app.shruticall.data

import android.content.Context
import app.shruticall.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class Role { TEACHER, STUDENT }

data class Profile(val id: String, val name: String, val role: Role, val sa: Shruti)

/** One of a teacher's students. Each keeps the same link from class to class, until the teacher makes a new one. */
data class Student(
    val name: String,
    val code: String = ClassLink.newCode(),
    val key: String = ClassLink.newKey(),
    /** Stays the same when the link changes, so that the class history does too. */
    val id: String = code,
) {
    fun withNewLink() = Student(name, id = id)
}

/** Everything the app remembers. It all stays on this phone. */
class Store(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("shruti-call", Context.MODE_PRIVATE)

    var profile: Profile?
        get() {
            val name = prefs.getString("name", null) ?: return null
            val sa = Shruti.fromCode(prefs.getInt("sa", -1)) ?: return null
            val role = if (prefs.getString("role", null) == Role.TEACHER.name) Role.TEACHER else Role.STUDENT
            return Profile(deviceId(), name, role, sa)
        }
        set(value) {
            if (value == null) return
            prefs.edit()
                .putString("name", value.name)
                .putString("role", value.role.name)
                .putInt("sa", value.sa.code)
                .apply()
        }

    /** The teacher's class server: its address, or an ID at LiveKit Cloud. Students get it from the class link. */
    var server: String
        get() = prefs.getString("server", null) ?: BuildConfig.CLASS_SERVER
        set(value) = prefs.edit().putString("server", value).apply()

    var students: List<Student>
        get() {
            val saved = JSONArray(prefs.getString("students", "[]")).let { list -> List(list.length(), list::getJSONObject) }
            val students = saved.map {
                val code = it.getString("code")
                if (it.has("key")) Student(it.getString("name"), code, it.getString("key"), it.optString("id", code)) else Student(it.getString("name"))
            }
            // The first test version had no keys. Its students get a new link, which must then stay the same.
            if (saved.any { !it.has("key") }) this.students = students
            return students
        }
        set(value) {
            val list = JSONArray()
            value.forEach { list.put(JSONObject().put("name", it.name).put("code", it.code).put("key", it.key).put("id", it.id)) }
            prefs.edit().putString("students", list.toString()).apply()
        }

    /** The last class a student was invited to. */
    var lastClass: ClassLink?
        get() = prefs.getString("lastClass", null)?.let(ClassLink::parse)
        set(value) = prefs.edit().putString("lastClass", value?.toUrl("")).apply()

    /** Whether the other person's voice is transposed in the class now or the next one. If not, it's the original. */
    var transposed: Boolean
        get() = prefs.getBoolean("transposed", true)
        set(value) = prefs.edit().putBoolean("transposed", value).apply()

    var otherOctave: Boolean
        get() = prefs.getBoolean("otherOctave", false)
        set(value) = prefs.edit().putBoolean("otherOctave", value).apply()

    private fun deviceId(): String = prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("id", it).apply()
    }
}
