package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.AbbreviationEntry
import io.github.jdreioe.wingmate.domain.AbbreviationRepository
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

class IosAbbreviationRepository : AbbreviationRepository {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val serializer = ListSerializer(AbbreviationEntry.serializer())
    private val store = IosPreferencesJsonStore(
        key = "abbreviations_v1",
        encode = { json.encodeToString(serializer, it) },
        decode = { json.decodeFromString(serializer, it) },
    )

    override suspend fun getAll(): List<AbbreviationEntry> =
        store.read(::emptyList).sortedBy { it.shortcut.lowercase() }

    override suspend fun add(entry: AbbreviationEntry) {
        val shortcut = entry.shortcut.trim()
        val expansion = entry.expansion.trim()
        if (shortcut.isEmpty() || expansion.isEmpty()) return
        store.update(::emptyList) { existing ->
            existing.filterNot { it.shortcut.equals(shortcut, ignoreCase = true) } +
                AbbreviationEntry(shortcut = shortcut, expansion = expansion)
        }
    }

    override suspend fun delete(shortcut: String) {
        store.update(::emptyList) { existing ->
            existing.filterNot { it.shortcut.equals(shortcut.trim(), ignoreCase = true) }
        }
    }

    override suspend fun clear() {
        store.replace(emptyList(), ::emptyList)
    }
}
