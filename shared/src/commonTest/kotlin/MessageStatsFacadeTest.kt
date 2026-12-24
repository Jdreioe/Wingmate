import io.github.jdreioe.wingmate.application.MessageStatsFacade
import io.github.jdreioe.wingmate.application.SettingsUseCase
import io.github.jdreioe.wingmate.domain.MessageStatsEvent
import io.github.jdreioe.wingmate.domain.MessageStatsOutcome
import io.github.jdreioe.wingmate.domain.SaidText
import io.github.jdreioe.wingmate.infrastructure.InMemoryMessageStatsRepository
import io.github.jdreioe.wingmate.infrastructure.InMemorySaidTextRepository
import io.github.jdreioe.wingmate.infrastructure.InMemorySettingsRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MessageStatsFacadeTest {
    private val repository = InMemoryMessageStatsRepository()
    private val history = InMemorySaidTextRepository()
    private val settings = SettingsUseCase(InMemorySettingsRepository())
    private val facade = MessageStatsFacade(settings, repository, history)

    @Test
    fun isOffUntilTurnedOn() = runTest {
        assertFalse(facade.preferences().enabled)
        facade.setEnabled(true)
        assertTrue(facade.preferences().enabled)
    }

    @Test
    fun exportLeavesTextOutWhenAskedAndTurningTextOffErasesIt() = runTest {
        repository.add(MessageStatsEvent(MessageStatsOutcome.Spoken, endedAt = 5_000, startedAt = 1_000, text = "Secret"))

        assertTrue("Secret" in facade.export(includeText = true))
        val export = facade.export(includeText = false)
        assertFalse("Secret" in export)
        assertTrue("\"wingmate-stats\"" in export)
        assertTrue("1970-01-01T00:00:01Z" in export)

        facade.setIncludeText(false)
        assertFalse("Secret" in facade.export(includeText = true))
        facade.deleteAll()
        assertEquals(emptyList(), repository.list())
    }

    @Test
    fun historyFollowsTheTextChoiceAndDisappearsWhenHistoryIsOff() = runTest {
        history.add(SaidText(date = 1_000, saidText = "Earlier"))
        assertTrue("Earlier" in facade.export(includeText = true))
        assertFalse("Earlier" in facade.export(includeText = false))
        assertEquals(emptyList(), repository.list())

        facade.setIncludeText(false)
        val export = facade.export(includeText = true)
        assertFalse("Earlier" in export)
        assertTrue("\"spokenFromHistory\": 1" in export)

        settings.update(settings.get().copy(historyVisible = false))
        assertTrue("\"spokenFromHistory\": 0" in facade.export(includeText = true))
    }
}
