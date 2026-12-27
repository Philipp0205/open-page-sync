package org.openpagesync.app

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.openpagesync.matcher.SqlDb
import org.openpagesync.matcher.SqlRow
import java.io.File

/** [SqlDb] on the framework sqlite, so the matcher's word index (fts4) works on the device. */
class AndroidSqlDb(path: File) : SqlDb {
    private val db: SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(path, null)

    /**
     * rawQuery binds every argument as text, which is wrong for LIMIT and docid ranges. Numbers are therefore
     * inlined as literals (safe: they are numbers) and only strings stay bound parameters.
     */
    private class Prepared(val sql: String, val bind: Array<String>)

    private fun prepare(sql: String, args: List<Any?>): Prepared {
        val out = StringBuilder()
        val bind = ArrayList<String>()
        var next = 0
        for (ch in sql) {
            if (ch != '?') { out.append(ch); continue }
            when (val a = args[next++]) {
                is Int, is Long -> out.append(a.toString())
                is Double -> out.append(a.toString())
                else -> { out.append('?'); bind.add(a?.toString() ?: "") }
            }
        }
        return Prepared(out.toString(), bind.toTypedArray())
    }

    override fun execute(sql: String, args: List<Any?>) {
        val p = prepare(sql, args)
        if (p.bind.isEmpty()) db.execSQL(p.sql) else db.execSQL(p.sql, arrayOf<Any?>(*p.bind))
    }

    override fun <T> query(sql: String, args: List<Any?>, map: (SqlRow) -> T): List<T> {
        val out = ArrayList<T>()
        val p = prepare(sql, args)
        db.rawQuery(p.sql, p.bind).use { c ->
            val row = CursorRow(c)
            while (c.moveToNext()) out.add(map(row))
        }
        return out
    }

    override fun transaction(block: () -> Unit) {
        db.beginTransaction()
        try {
            block()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun close() = db.close()

    private class CursorRow(private val c: Cursor) : SqlRow {
        override fun string(i: Int): String = c.getString(i)
        override fun long(i: Int): Long = c.getLong(i)
    }
}
