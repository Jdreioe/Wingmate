import io.github.jdreioe.wingmate.domain.MessageStatsEvent
import io.github.jdreioe.wingmate.domain.MessageStatsOutcome
import io.github.jdreioe.wingmate.infrastructure.JsonLinesMessageStatsRepository
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JsonLinesMessageStatsRepositoryTest {
    private val root = Files.createTempDirectory("message-stats").toFile()
    private val directory = root.toOkioPath() / "stats"
    private val file = root.resolve("stats/message_stats.jsonl")

    private fun repository() = JsonLinesMessageStatsRepository(FileSystem.SYSTEM, directory)
    private fun event(at: Long, text: String? = "Hi") = MessageStatsEvent(MessageStatsOutcome.Spoken, at, text = text)

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun keepsEventsInOrderAcrossInstancesAndDeletesThemAll() = runBlocking {
        repository().add(event(1))
        repository().add(event(2))
        assertEquals(listOf(1L, 2L), repository().list().map { it.endedAt })
        repository().clear()
        assertFalse(file.exists())
        assertEquals(emptyList(), repository().list())
    }

    @Test
    fun aCutShortEventNeverTakesAnotherWithIt() = runBlocking {
        repository().add(event(1))
        file.appendText("{\"outcome\":\"spo")
        repository().add(event(2))
        assertEquals(listOf(1L, 2L), repository().list().map { it.endedAt })
    }

    @Test
    fun removingTextLeavesNoTraceOfItInTheFile() = runBlocking {
        val repository = repository()
        repository.add(event(1, "Secret"))
        assertTrue("Secret" in file.readText())
        repository.removeText()
        assertFalse("Secret" in file.readText())
        assertEquals(1, repository.list().size)
    }

    @Test
    fun dropsEventsOlderThanAYear() = runBlocking {
        val year = 365L * 86_400_000
        repository().add(event(1))
        repository().add(event(year))
        repository().add(event(year + 2))
        assertEquals(listOf(year, year + 2), repository().list().map { it.endedAt })
    }
}
