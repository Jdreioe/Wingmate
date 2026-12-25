package io.github.jdreioe.wingmate.infrastructure

import android.content.ContentValues
import android.content.Context
import io.github.jdreioe.wingmate.domain.Phrase
import io.github.jdreioe.wingmate.domain.PhraseRepository
import io.github.jdreioe.wingmate.domain.OperationalLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

class AndroidSqlPhraseRepository(private val context: Context) : PhraseRepository {
    private val helper by lazy { AndroidSqlOpenHelper.shared(context) }
    private val repositoryDispatcher = Dispatchers.IO.limitedParallelism(1)

    override suspend fun getAll(): List<Phrase> = withContext(repositoryDispatcher) {
        val db = helper.readableDatabase
        val list = db.query("phrases", null, null, null, null, null, "ordering ASC").use { cursor ->
            val phrases = mutableListOf<Phrase>()
            while (cursor.moveToNext()) {
                val id = cursor.getString(cursor.getColumnIndexOrThrow("id"))
                val text = cursor.getString(cursor.getColumnIndexOrThrow("text"))
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                val bg = cursor.getString(cursor.getColumnIndexOrThrow("background_color"))
                val imageUrlIdx = cursor.getColumnIndex("image_url")
                val imageUrl = if (imageUrlIdx >= 0) cursor.getString(imageUrlIdx) else null
                val parentId = cursor.getString(cursor.getColumnIndexOrThrow("parent_id"))
                val linkedBoardIdx = cursor.getColumnIndex("linked_board_id")
                val linkedBoardId = if (linkedBoardIdx >= 0) cursor.getString(linkedBoardIdx) else null
                val createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"))
                val recPathIdx = cursor.getColumnIndex("recording_path")
                val recordingPath = if (recPathIdx >= 0) cursor.getString(recPathIdx) else null
                val isHiddenIdx = cursor.getColumnIndex("is_hidden")
                val isHidden = if (isHiddenIdx >= 0) cursor.getInt(isHiddenIdx) == 1 else false
                phrases += Phrase(
                    id = id, 
                    text = text, 
                    name = name, 
                    backgroundColor = bg, 
                    imageUrl = imageUrl,
                    parentId = parentId, 
                    linkedBoardId = linkedBoardId,
                    createdAt = createdAt, 
                    recordingPath = recordingPath,
                    isHidden = isHidden
                )
            }
            phrases
        }
        OperationalLogger.debug("phrase.load", "succeeded", count = list.size)
        return@withContext list
    }

    override suspend fun add(phrase: Phrase): Phrase = withContext(repositoryDispatcher) {
        val db = helper.writableDatabase
        val id = phrase.id.ifBlank { UUID.randomUUID().toString() }
        val createdAt = if (phrase.createdAt == 0L) System.currentTimeMillis() else phrase.createdAt
        // compute ordering as max+1
        val ord = db.rawQuery("SELECT COALESCE(MAX(ordering), -1) FROM phrases", null).use { maxCur ->
            if (maxCur.moveToFirst()) maxCur.getInt(0) else -1
        }
        val values = ContentValues().apply {
            put("id", id)
            put("text", phrase.text)
            put("name", phrase.name)
            put("background_color", phrase.backgroundColor)
            put("image_url", phrase.imageUrl)
            put("parent_id", phrase.parentId)
            put("linked_board_id", phrase.linkedBoardId)
            put("created_at", createdAt)
            put("recording_path", phrase.recordingPath)
            put("is_hidden", phrase.isHidden)
            put("ordering", ord + 1)
        }
        db.insertOrThrow("phrases", null, values)
        return@withContext Phrase(
            id = id, 
            text = phrase.text, 
            name = phrase.name, 
            backgroundColor = phrase.backgroundColor, 
            imageUrl = phrase.imageUrl,
            parentId = phrase.parentId, 
            linkedBoardId = phrase.linkedBoardId,
            createdAt = createdAt,
            recordingPath = phrase.recordingPath,
            isHidden = phrase.isHidden
        )
    }

    override suspend fun update(phrase: Phrase): Phrase = withContext(repositoryDispatcher) {
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("text", phrase.text)
            put("name", phrase.name)
            put("background_color", phrase.backgroundColor)
            put("image_url", phrase.imageUrl)
            put("parent_id", phrase.parentId)
            put("linked_board_id", phrase.linkedBoardId)
            put("recording_path", phrase.recordingPath)
            put("is_hidden", phrase.isHidden)
        }
        db.update("phrases", values, "id = ?", arrayOf(phrase.id))
        return@withContext phrase
    }

    override suspend fun delete(id: String) = withContext(repositoryDispatcher) {
        val db = helper.writableDatabase
        db.delete("phrases", "id = ?", arrayOf(id))
        Unit
    }

    override suspend fun deleteAll(ids: List<String>) = withContext(repositoryDispatcher) {
        if (ids.isEmpty()) return@withContext
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { id ->
                db.delete("phrases", "id = ?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override suspend fun move(fromIndex: Int, toIndex: Int) = withContext(repositoryDispatcher) {
        // Simple ordering swap implementation: read all ids and reorder
        val db = helper.writableDatabase
        val ids = db.query("phrases", arrayOf("id"), null, null, null, null, "ordering ASC").use { cursor ->
            val found = mutableListOf<String>()
            while (cursor.moveToNext()) found += cursor.getString(cursor.getColumnIndexOrThrow("id"))
            found
        }
        if (fromIndex < 0 || toIndex < 0 || fromIndex >= ids.size || toIndex >= ids.size) return@withContext
        val id = ids.removeAt(fromIndex)
        ids.add(toIndex, id)
        db.beginTransaction()
        try {
            ids.forEachIndexed { idx, pid ->
                val vals = ContentValues().apply { put("ordering", idx) }
                db.update("phrases", vals, "id = ?", arrayOf(pid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override suspend fun restoreAtIndices(entries: List<Pair<Phrase, Int>>) = withContext(repositoryDispatcher) {
        if (entries.isEmpty()) return@withContext
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val orderedIds = db.query("phrases", arrayOf("id"), null, null, null, null, "ordering ASC").use { cursor ->
                val found = mutableListOf<String>()
                while (cursor.moveToNext()) found += cursor.getString(cursor.getColumnIndexOrThrow("id"))
                found
            }
            val existingIds = orderedIds.toMutableSet()
            val toInsert = entries
                .filter { (phrase, _) -> phrase.id.isNotBlank() && existingIds.add(phrase.id) }
                .sortedBy { it.second }
            if (toInsert.isNotEmpty()) {
                toInsert.forEach { (phrase, targetIndex) ->
                    val createdAt = if (phrase.createdAt == 0L) System.currentTimeMillis() else phrase.createdAt
                    val values = ContentValues().apply {
                        put("id", phrase.id)
                        put("text", phrase.text)
                        put("name", phrase.name)
                        put("background_color", phrase.backgroundColor)
                        put("image_url", phrase.imageUrl)
                        put("parent_id", phrase.parentId)
                        put("linked_board_id", phrase.linkedBoardId)
                        put("created_at", createdAt)
                        put("recording_path", phrase.recordingPath)
                        put("is_hidden", phrase.isHidden)
                        put("ordering", orderedIds.size)
                    }
                    db.insertOrThrow("phrases", null, values)
                    orderedIds.add(targetIndex.coerceIn(0, orderedIds.size), phrase.id)
                }
                orderedIds.forEachIndexed { idx, pid ->
                    val vals = ContentValues().apply { put("ordering", idx) }
                    db.update("phrases", vals, "id = ?", arrayOf(pid))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
