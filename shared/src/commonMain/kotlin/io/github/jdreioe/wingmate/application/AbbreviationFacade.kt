package io.github.jdreioe.wingmate.application

import io.github.jdreioe.wingmate.domain.AbbreviationEntry
import io.github.jdreioe.wingmate.domain.AbbreviationRepository
import kotlin.coroutines.cancellation.CancellationException

/**
 * Shared boundary for Communicator-defined abbreviations (e.g. `ty` -> `Thank you`).
 * Suspend members throw only [NativeFailure] or coroutine cancellation.
 */
class AbbreviationFacade(
    private val repository: AbbreviationRepository,
) {
    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun list(): List<AbbreviationEntry> = nativeCall { repository.getAll() }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun add(shortcut: String, expansion: String): List<AbbreviationEntry> = nativeCall {
        val cleanShortcut = shortcut.trim()
        val cleanExpansion = expansion.trim()
        if (cleanShortcut.isEmpty() || cleanExpansion.isEmpty() || cleanShortcut.any(Char::isWhitespace)) {
            throw NativeFailure(NativeFailureKind.Validation)
        }
        repository.add(AbbreviationEntry(shortcut = cleanShortcut, expansion = cleanExpansion))
        repository.getAll()
    }

    @Throws(NativeFailure::class, CancellationException::class)
    suspend fun delete(shortcut: String): List<AbbreviationEntry> = nativeCall {
        repository.delete(shortcut)
        repository.getAll()
    }
}
