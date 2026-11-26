package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.AbbreviationEntry
import io.github.jdreioe.wingmate.domain.AbbreviationRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class InMemoryAbbreviationRepository : AbbreviationRepository {
    private val mutex = Mutex()
    private val items = mutableListOf<AbbreviationEntry>()

    override suspend fun getAll(): List<AbbreviationEntry> = mutex.withLock {
        items.sortedBy { it.shortcut.lowercase() }
    }

    override suspend fun add(entry: AbbreviationEntry) = mutex.withLock {
        val shortcut = entry.shortcut.trim()
        val expansion = entry.expansion.trim()
        if (shortcut.isEmpty() || expansion.isEmpty()) return@withLock
        items.removeAll { it.shortcut.equals(shortcut, ignoreCase = true) }
        items.add(AbbreviationEntry(shortcut = shortcut, expansion = expansion))
        Unit
    }

    override suspend fun delete(shortcut: String) = mutex.withLock {
        items.removeAll { it.shortcut.equals(shortcut.trim(), ignoreCase = true) }
        Unit
    }

    override suspend fun clear() = mutex.withLock {
        items.clear()
    }
}
