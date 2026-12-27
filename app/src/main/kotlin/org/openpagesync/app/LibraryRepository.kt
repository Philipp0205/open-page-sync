package org.openpagesync.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** The library: a json file in app storage plus an in-memory flow. One instance per process (the worker shares it). */
class LibraryRepository private constructor(private val appContext: Context) {
    private val file = File(appContext.filesDir, "library.json")
    private val lock = Any()
    private val _books = MutableStateFlow(load())
    val books: StateFlow<List<Book>> = _books.asStateFlow()

    private fun load(): List<Book> = try {
        if (file.exists()) LibraryJson.read(file.readText()) else emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun save(list: List<Book>) {
        val tmp = File(file.parentFile, "library.json.tmp")
        tmp.writeText(LibraryJson.write(list))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    fun get(id: String): Book? = _books.value.firstOrNull { it.id == id }

    fun add(book: Book) = synchronized(lock) {
        val list = _books.value + book
        save(list)
        _books.value = list
    }

    /** Applies [change] to the book if it exists and [only] accepts its current state. Returns whether it applied. */
    fun update(id: String, persist: Boolean = true, only: (Book) -> Boolean = { true }, change: (Book) -> Book): Boolean =
        synchronized(lock) {
            val cur = _books.value.firstOrNull { it.id == id } ?: return false
            if (!only(cur)) return false
            val list = _books.value.map { if (it.id == id) change(it) else it }
            if (persist) save(list)
            _books.value = list
            true
        }

    fun remove(id: String) = synchronized(lock) {
        val list = _books.value.filterNot { it.id == id }
        save(list)
        _books.value = list
    }

    fun bookDir(id: String): File = File(appContext.filesDir, "books/$id").apply { mkdirs() }

    fun indexFile(id: String): File = File(bookDir(id), "index.db")

    companion object {
        @Volatile private var instance: LibraryRepository? = null

        fun get(context: Context): LibraryRepository =
            instance ?: synchronized(this) {
                instance ?: LibraryRepository(context.applicationContext).also { instance = it }
            }
    }
}
