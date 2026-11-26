package io.github.jdreioe.wingmate.domain

import kotlinx.serialization.Serializable

/**
 * A Communicator-defined shorthand that expands into a longer phrase when typed
 * followed by whitespace or sentence punctuation (for example `ty` -> `Thank you`).
 */
@Serializable
data class AbbreviationEntry(
    val shortcut: String,
    val expansion: String,
)

interface AbbreviationRepository {
    suspend fun getAll(): List<AbbreviationEntry>
    suspend fun add(entry: AbbreviationEntry)
    suspend fun delete(shortcut: String)
    suspend fun clear()
}
