package io.github.jdreioe.wingmate.domain

/**
 * The sentence Wingmate speaks to the other person at the start of a phone call (#436), telling
 * them they're talking to someone using a speech device. It's spoken, so it follows the user's
 * primary speech language, not the app's UI language. Unsupported languages fall back to English.
 */
object CallIntroduction {
    fun text(languageTag: String, userName: String): String {
        val name = userName.trim()
        return when (languageTag.substringBefore('-').substringBefore('_').lowercase()) {
            "da" -> "Du taler med ${name.ifEmpty { "mig" }} igennem en talemaskine. Det tager lige lidt ekstra tid."
            "de" -> "Sie sprechen mit ${name.ifEmpty { "mir" }} über einen Sprachcomputer. Das dauert etwas länger."
            else -> "You're talking to ${name.ifEmpty { "me" }} through a speech device. It takes a little extra time."
        }
    }
}
