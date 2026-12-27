package org.openpagesync.matcher

import java.sql.Connection
import java.sql.DriverManager

/** One result row; columns are 0-based. */
interface SqlRow {
    fun string(i: Int): String
    fun long(i: Int): Long
    fun int(i: Int): Int = long(i).toInt()
}

/**
 * The tiny slice of SQL the word index needs, so the same matcher code runs on the jvm (sqlite-jdbc)
 * and on android (android.database.sqlite). Arguments are bound as String, Long, Int or Double.
 */
interface SqlDb : AutoCloseable {
    fun execute(sql: String, args: List<Any?> = emptyList())
    fun <T> query(sql: String, args: List<Any?> = emptyList(), map: (SqlRow) -> T): List<T>

    /** Runs [block] in one transaction: commit on success, roll back on exception. */
    fun transaction(block: () -> Unit)
}

/** sqlite-jdbc implementation, used by the jvm cli and the tests. */
class JdbcSqlDb(path: String) : SqlDb {
    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:$path")

    private fun bind(ps: java.sql.PreparedStatement, args: List<Any?>) {
        args.forEachIndexed { i, a ->
            when (a) {
                null -> ps.setNull(i + 1, java.sql.Types.NULL)
                is Int -> ps.setInt(i + 1, a)
                is Long -> ps.setLong(i + 1, a)
                is Double -> ps.setDouble(i + 1, a)
                else -> ps.setString(i + 1, a.toString())
            }
        }
    }

    override fun execute(sql: String, args: List<Any?>) {
        conn.prepareStatement(sql).use { ps -> bind(ps, args); ps.executeUpdate() }
    }

    override fun <T> query(sql: String, args: List<Any?>, map: (SqlRow) -> T): List<T> {
        val out = ArrayList<T>()
        conn.prepareStatement(sql).use { ps ->
            bind(ps, args)
            ps.executeQuery().use { rs ->
                val row = object : SqlRow {
                    override fun string(i: Int): String = rs.getString(i + 1)
                    override fun long(i: Int): Long = rs.getLong(i + 1)
                }
                while (rs.next()) out.add(map(row))
            }
        }
        return out
    }

    private var depth = 0

    /** Nested calls join the outer transaction, as on android. */
    override fun transaction(block: () -> Unit) {
        if (depth > 0) { block(); return }
        conn.autoCommit = false
        depth++
        try {
            block()
            conn.commit()
        } catch (t: Throwable) {
            conn.rollback()
            throw t
        } finally {
            depth--
            conn.autoCommit = true
        }
    }

    override fun close() = conn.close()
}
