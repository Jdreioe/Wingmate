package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.application.BoardSetSpeechCacheUseCase
import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.BoardsFacade
import io.github.jdreioe.wingmate.domain.BoardRepository
import io.github.jdreioe.wingmate.domain.BoardSetRepository
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfBoardSet
import io.github.jdreioe.wingmate.domain.obf.requireValid
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardRepository
import io.github.jdreioe.wingmate.infrastructure.InMemoryBoardSetRepository
import org.koin.core.Koin

internal class EditReadContext(
    val boardSets: BoardSetRepository,
    val boards: BoardRepository,
    val facade: BoardsFacade,
)

/** Only the editor sees these graphs. Unchanged Pages are shared across undo steps. */
internal class ScreenEditSession(val original: BoardSetGraph, private val koin: Koin) {
    private val history = mutableListOf(original)
    val current: BoardSetGraph get() = history.last()
    val canUndo: Boolean get() = history.size > 1
    val isDirty: Boolean get() = current != original

    fun undo() {
        if (canUndo) history.removeLast()
    }

    fun ownsScreen(boardSetId: String): Boolean = boardSetId == original.boardSet.id

    fun ownsBoard(boardId: String): Boolean =
        boardId in current.boardSet.boardIds || boardId in original.boardSet.boardIds

    fun boardSet(): ObfBoardSet = current.boardSet

    fun board(boardId: String): ObfBoard? = current.boards.firstOrNull { it.id == boardId }

    // A command can perform several repository writes (e.g. upsert then resize, or settings + background).
    // Only publish its result after every write succeeds, with sync and cloud caching off.
    suspend fun <T> edit(command: suspend (EditReadContext) -> T): T {
        val ctx = context()
        val result = command(ctx)
        val set = ctx.facade.listBoardSets().single().copy(updatedAt = original.boardSet.updatedAt)
        val next = BoardSetGraph(set, set.boardIds.map { requireNotNull(ctx.facade.getBoard(it)) })
        if (next != current) {
            next.requireValid()
            history.add(next)
        }
        return result
    }

    suspend fun context(): EditReadContext {
        val sets = InMemoryBoardSetRepository().apply { saveBoardSet(current.boardSet) }
        val pages = InMemoryBoardRepository().apply { saveBoards(current.boards) }
        val cache = BoardSetSpeechCacheUseCase(sets, pages, koin.get(), koin.get(), koin.get())
        cache.setOnline(false)
        val facade = BoardsFacade(
            boardSetUseCase = BoardSetUseCase(sets, pages, koin.get()),
            boardRepository = pages,
            settingsUseCase = koin.get(),
            boardSetSpeechCache = cache,
            shareService = koin.get(),
            speechDocuments = koin.get(),
        )
        return EditReadContext(sets, pages, facade)
    }

    suspend fun facade(): BoardsFacade = context().facade
}
