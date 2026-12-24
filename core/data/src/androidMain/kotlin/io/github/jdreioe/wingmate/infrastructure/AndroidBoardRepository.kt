package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.PersistenceError
import io.github.jdreioe.wingmate.domain.PersistenceException
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.Path.Companion.toOkioPath

/**
 * Persists complete OBF boards on Android, one file per Page.
 *
 * Earlier versions kept every Page of every Screen in one preferences string, so opening a single
 * Page decoded them all. That string is migrated on first access and only then removed; if it
 * cannot be read it is left in place and reported, never treated as an empty library.
 */
class AndroidBoardRepository private constructor(
    private val delegate: SplitBoardFileRepository,
) : BoardRepository by delegate {
    constructor(context: Context) : this(
        SplitBoardFileRepository(
            rootDirectory = context.filesDir.resolve(DIRECTORY).toOkioPath(),
            readLegacy = { readLegacyBoards(context) },
            removeLegacy = { legacyPreferences(context).edit().remove(LEGACY_BOARDS_KEY).commit() },
            ioDispatcher = Dispatchers.IO,
        )
    )

    private companion object {
        const val DIRECTORY = "wingmate"

        /** Shared with [AndroidBoardSetRepository], which still keeps its small index there. */
        const val LEGACY_PREFERENCES_NAME = "wingmate_board_storage"
        const val LEGACY_BOARDS_KEY = "obf_boards_v1"

        fun legacyPreferences(context: Context) =
            context.getSharedPreferences(LEGACY_PREFERENCES_NAME, Context.MODE_PRIVATE)

        fun readLegacyBoards(context: Context): List<ObfBoard>? = try {
            legacyPreferences(context).getString(LEGACY_BOARDS_KEY, null)?.let { encoded ->
                Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(ObfBoard.serializer()), encoded)
            }
        } catch (error: ClassCastException) {
            throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
        } catch (error: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException.
            throw PersistenceException(PersistenceError.CorruptOrUnsupported, error)
        }
    }
}
