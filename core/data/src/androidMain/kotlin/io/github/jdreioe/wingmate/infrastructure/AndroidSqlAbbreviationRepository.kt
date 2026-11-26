package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
import io.github.jdreioe.wingmate.domain.AbbreviationEntry
import io.github.jdreioe.wingmate.domain.AbbreviationRepository
import io.github.jdreioe.wingmate.domain.PersistenceError
import io.github.jdreioe.wingmate.domain.PersistenceException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

class AndroidSqlAbbreviationRepository(
    private val context: Context,
) : AbbreviationRepository {
    private val helper by lazy { AndroidSqlOpenHelper(context) }
    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }

    init {
        helper.writableDatabase.execSQL(
            """
            CREATE TABLE IF NOT EXISTS abbreviations (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                data TEXT
            )
            """.trimIndent()
        )
        helper.writableDatabase.execSQL(
            """
            CREATE TABLE IF NOT EXISTS abbreviations_corrupt (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                data TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override suspend fun getAll(): List<AbbreviationEntry> = withContext(Dispatchers.IO) {
        mutex.withLock { persistenceOperation { loadAll() } }
    }

    override suspend fun add(entry: AbbreviationEntry) = withContext(Dispatchers.IO) {
        mutex.withLock {
            persistenceOperation {
                val shortcut = entry.shortcut.trim()
                val expansion = entry.expansion.trim()
                if (shortcut.isEmpty() || expansion.isEmpty()) return@persistenceOperation
                val list = loadAll().toMutableList()
                list.removeAll { it.shortcut.equals(shortcut, ignoreCase = true) }
                list.add(AbbreviationEntry(shortcut = shortcut, expansion = expansion))
                saveAll(list)
            }
        }
    }

    override suspend fun delete(shortcut: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            persistenceOperation {
                val list = loadAll().toMutableList()
                list.removeAll { it.shortcut.equals(shortcut.trim(), ignoreCase = true) }
                saveAll(list)
            }
        }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            persistenceOperation {
                loadAll()
                saveAll(emptyList())
            }
        }
    }

    private fun loadAll(): List<AbbreviationEntry> {
        val db = helper.readableDatabase
        val cursor = db.query("abbreviations", arrayOf("data"), "id = 1", null, null, null, null)
        return try {
            if (!cursor.moveToFirst()) return emptyList()
            val text = cursor.getString(cursor.getColumnIndexOrThrow("data")) ?: return emptyList()
            try {
                json.decodeFromString(ListSerializer(AbbreviationEntry.serializer()), text)
                    .sortedBy { it.shortcut.lowercase() }
            } catch (error: kotlinx.serialization.SerializationException) {
                quarantine(text)
                throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
            }
        } finally {
            cursor.close()
        }
    }

    private fun saveAll(list: List<AbbreviationEntry>) {
        val db = helper.writableDatabase
        val text = json.encodeToString(ListSerializer(AbbreviationEntry.serializer()), list)
        db.execSQL("INSERT OR REPLACE INTO abbreviations (id, data) VALUES (1, ?)", arrayOf(text))
    }

    private fun quarantine(text: String) {
        runCatching {
            helper.writableDatabase.execSQL(
                "INSERT OR IGNORE INTO abbreviations_corrupt (id, data) VALUES (1, ?)",
                arrayOf(text),
            )
        }
    }

    private inline fun <T> persistenceOperation(block: () -> T): T = try {
        block()
    } catch (error: PersistenceException) {
        throw error
    } catch (error: kotlinx.serialization.SerializationException) {
        throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
    } catch (error: Exception) {
        throw PersistenceException(PersistenceError.Io, error)
    }
}
