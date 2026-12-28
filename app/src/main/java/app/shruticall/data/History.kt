package app.shruticall.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Every class this phone has been in. It all stays on this phone. Use it away from the main thread. */
class History private constructor(context: Context) : SQLiteOpenHelper(context.applicationContext, "history.db", null, 1) {

    private val edits = MutableStateFlow(0)

    /** Goes up by one whenever a record changes. */
    val changes: StateFlow<Int> = edits.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) = db.execSQL(
        """
        CREATE TABLE classes (
            id INTEGER PRIMARY KEY,
            person TEXT NOT NULL,
            role TEXT NOT NULL,
            name TEXT NOT NULL,
            started INTEGER NOT NULL,
            ended INTEGER NOT NULL,
            my_sa INTEGER NOT NULL,
            other_sa INTEGER NOT NULL,
            note TEXT NOT NULL DEFAULT ''
        )
        """,
    )

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** Starts a record. A class that dropped and came back within [SAME_CLASS_MS] carries on in the old one. */
    fun begin(key: String, role: Role, name: String, mySa: Shruti, otherSa: Shruti): ClassRecord {
        val now = System.currentTimeMillis()
        val open = read("person = ? AND role = ? AND ended > ?", key, role.name, "${now - SAME_CLASS_MS}").firstOrNull()
        if (open != null) return open
        val values = ContentValues().apply {
            put("person", key)
            put("role", role.name)
            put("name", name)
            put("started", now)
            put("ended", now)
            put("my_sa", mySa.code)
            put("other_sa", otherSa.code)
        }
        val id = writableDatabase.insertOrThrow("classes", null, values)
        edits.update { it + 1 }
        return ClassRecord(id, key, role, name, now, now, mySa, otherSa)
    }

    /** The class is still on, or has just ended. */
    fun extend(id: Long) = change("UPDATE classes SET ended = MAX(ended, ?) WHERE id = ?", System.currentTimeMillis(), id)

    fun setNote(id: Long, note: String) = change("UPDATE classes SET note = ? WHERE id = ?", note, id)

    fun delete(id: Long) = change("DELETE FROM classes WHERE id = ?", id)

    /** Newest first. */
    fun all(): List<ClassRecord> = read("1")

    private fun change(sql: String, vararg values: Any) {
        writableDatabase.execSQL(sql, values)
        edits.update { it + 1 }
    }

    private fun read(where: String, vararg values: String): List<ClassRecord> =
        readableDatabase.rawQuery(
            "SELECT id, person, role, name, started, ended, my_sa, other_sa, note FROM classes WHERE $where ORDER BY started DESC",
            values,
        ).use { row ->
            buildList {
                while (row.moveToNext()) {
                    add(
                        ClassRecord(
                            id = row.getLong(0),
                            key = row.getString(1),
                            role = Role.valueOf(row.getString(2)),
                            name = row.getString(3),
                            startedAt = row.getLong(4),
                            endedAt = row.getLong(5),
                            mySa = Shruti.fromCode(row.getInt(6)) ?: continue,
                            otherSa = Shruti.fromCode(row.getInt(7)) ?: continue,
                            note = row.getString(8),
                        ),
                    )
                }
            }
        }

    companion object {
        private const val SAME_CLASS_MS = 15 * 60_000L

        @Volatile
        private var only: History? = null

        fun of(context: Context): History = only ?: synchronized(this) { only ?: History(context).also { only = it } }
    }
}
