package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.PredictionResult
import io.github.jdreioe.wingmate.domain.SaidText
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalTextPredictionServiceTest {
    @Test
    fun observersShareLoadingAndRefreshWithoutAnotherKeystroke() = runBlocking {
        withServiceScope { scope ->
            val started = CompletableDeferred<Unit>()
            val dictionary = CompletableDeferred<List<Pair<String, Int>>>()
            var loads = 0
            val service = LocalTextPredictionService(MutableStateFlow("en"), History(), {
                loads++
                started.complete(Unit)
                dictionary.await()
            }, scope)
            val emissions = mutableListOf<PredictionResult>()
            val first = async {
                service.predictions("he").onEach { emissions.add(it) }.first { it.words.isNotEmpty() }
            }
            started.await()
            assertEquals(null, service.predictionSnapshot("he", 5, 5))
            val second = async { service.predictions("h").first { it.words.isNotEmpty() } }
            dictionary.complete(listOf("hello" to 100))

            assertEquals(listOf("hello"), first.await().words)
            assertEquals(listOf("hello"), second.await().words)
            assertEquals(PredictionResult(), emissions.first())
            assertTrue(service.predictionSnapshot("zzz", 5, 5)?.words?.isEmpty() == true)
            assertEquals(1, loads)
        }
    }

    @Test
    fun closingOneScreenDoesNotCancelSharedLoading() = runBlocking {
        withServiceScope { scope ->
            val started = CompletableDeferred<Unit>()
            val dictionary = CompletableDeferred<List<Pair<String, Int>>>()
            var loads = 0
            val service = LocalTextPredictionService(MutableStateFlow("en"), History(), {
                loads++
                started.complete(Unit)
                dictionary.await()
            }, scope)
            val leavingScreen = async { service.predictions("he").first { it.words.isNotEmpty() } }
            started.await()
            leavingScreen.cancel()
            dictionary.complete(listOf("hello" to 100))

            assertEquals(listOf("hello"), service.predictions("he").first { it.words.isNotEmpty() }.words)
            assertEquals(1, loads)
        }
    }

    @Test
    fun languageChangeCancelsAnOutdatedLoad() = runBlocking {
        withServiceScope { scope ->
            val language = MutableStateFlow("en")
            val englishStarted = CompletableDeferred<Unit>()
            val englishCancelled = CompletableDeferred<Unit>()
            val service = LocalTextPredictionService(language, History(), { selected ->
                if (selected == "en") {
                    englishStarted.complete(Unit)
                    try {
                        CompletableDeferred<Unit>().await()
                    } finally {
                        englishCancelled.complete(Unit)
                    }
                }
                listOf("vand" to 100)
            }, scope)
            val result = async { service.predictions("").first { it.words.isNotEmpty() } }
            englishStarted.await()
            language.value = "da"

            assertEquals(listOf("vand"), result.await().words)
            englishCancelled.await()
        }
    }

    @Test
    fun historyRefreshRetainsDictionaryAndReplacesRemovedHistory() = runBlocking {
        withServiceScope { scope ->
            val history = History(mutableListOf(SaidText(saidText = "tea")))
            val service = LocalTextPredictionService(MutableStateFlow("en"), history, {
                listOf("hello" to 100)
            }, scope)
            assertTrue("tea" in service.predictions("").first { it.words.isNotEmpty() }.words)
            history.items.add(SaidText(saidText = "water"))
            service.refresh()
            val updated = service.predictions("").first { "water" in it.words }
            assertTrue(updated.words.containsAll(listOf("tea", "hello", "water")))

            history.items.clear()
            service.refresh()
            val cleared = service.predictions("").first { it.words == listOf("hello") }
            assertFalse("tea" in cleared.words)
        }
    }

    @Test
    fun speakingKeepsSuggestionsWhileTheMessageIsLearned() = runBlocking {
        withServiceScope { scope ->
            val history = History(mutableListOf(SaidText(saidText = "tea")))
            var loads = 0
            val service = LocalTextPredictionService(MutableStateFlow("en"), history, {
                loads++
                listOf("hello" to 100)
            }, scope)
            val emissions = mutableListOf<PredictionResult>()
            service.predictions("").first { "hello" in it.words }
            val observer = async(start = CoroutineStart.UNDISPATCHED) {
                service.predictions("").onEach { emissions.add(it) }.first { "water" in it.words }
            }
            // Android lists the newest Message first.
            history.items.add(0, SaidText(saidText = "water"))
            service.refresh()
            observer.await()

            assertTrue(emissions.all { it.words.containsAll(listOf("tea", "hello")) })
            assertEquals(1, loads)
        }
    }

    @Test
    fun repeatedRefreshesLearnEachMessageOnce() = runBlocking {
        withServiceScope { scope ->
            val history = History(mutableListOf(SaidText(saidText = "tea"), SaidText(saidText = "tea")))
            val service = LocalTextPredictionService(MutableStateFlow("en"), history, { listOf("hello" to 10) }, scope)
            service.predictions("").first { "tea" in it.words }
            history.items.add(SaidText(saidText = "water"))
            repeat(5) { service.refresh() }
            service.predictions("").first { "water" in it.words }
            // One more "water" only ties with "tea" if neither was counted again.
            history.items.add(SaidText(saidText = "water"))
            history.items.add(SaidText(saidText = "done"))
            service.refresh()
            val words = service.predictions("").first { "done" in it.words }.words
            assertEquals(listOf("tea", "water", "done", "hello"), words)
        }
    }

    @Test
    fun missingDictionaryDoesNotHoldBackNewMessages() = runBlocking {
        withServiceScope { scope ->
            var stalled = false
            val history = History(mutableListOf(SaidText(saidText = "tea")))
            val service = LocalTextPredictionService(MutableStateFlow("en"), history, {
                if (stalled) CompletableDeferred<Unit>().await()
                emptyList()
            }, scope)
            service.predictions("").first { "tea" in it.words }
            stalled = true
            history.items.add(SaidText(saidText = "water"))
            service.refresh()
            val words = service.predictions("").first { "water" in it.words }.words
            assertTrue("tea" in words)
        }
    }

    @Test
    fun dictionaryFailureFallsBackToVisibleLocalHistoryAndCanRetry() = runBlocking {
        withServiceScope { scope ->
            var offline = true
            val history = History(mutableListOf(
                SaidText(saidText = "water"),
                SaidText(saidText = "hidden", visibleInHistory = false),
            ))
            val service = LocalTextPredictionService(MutableStateFlow("en"), history, {
                if (offline) error("Fixture dictionary unavailable")
                listOf("hello" to 100)
            }, scope)
            assertEquals(listOf("water"), service.predictions("").first { it.words.isNotEmpty() }.words)
            offline = false
            service.refresh()
            assertTrue("hello" in service.predictions("").first { "hello" in it.words }.words)
        }
    }

    @Test
    fun historyReadFailureStillAllowsDictionaryPredictions() = runBlocking {
        withServiceScope { scope ->
            val history = History().also { it.failReads = true }
            val service = LocalTextPredictionService(MutableStateFlow("en"), history, {
                listOf("hello" to 100)
            }, scope)
            assertEquals(listOf("hello"), service.predictions("he").first { it.words.isNotEmpty() }.words)
        }
    }

    @Test
    fun offlineSeedCorpusProvidesNextWordPredictionsWithoutNetwork() = runBlocking {
        withServiceScope { scope ->
            val service = LocalTextPredictionService(
                languages = MutableStateFlow("da-DK"),
                historyRepository = History(),
                // A stalled download must not hold the sentences back.
                loadDictionary = { CompletableDeferred<List<Pair<String, Int>>>().await() },
                scope = scope,
                loadSeedCorpus = OfflineLanguageSeedCorpus::sentencesFor,
            )
            val result = service.predictions("Jeg vil ").first { it.words.isNotEmpty() }
            assertTrue("gerne" in result.words)
        }
    }

    @Test
    fun repeatedPersonalSpeechOutranksTheSeedCorpus() = runBlocking {
        withServiceScope { scope ->
            val service = LocalTextPredictionService(
                languages = MutableStateFlow("en"),
                historyRepository = History(MutableList(3) { SaidText(saidText = "I am dancing", visibleInHistory = true) }),
                loadDictionary = { emptyList() },
                scope = scope,
                loadSeedCorpus = OfflineLanguageSeedCorpus::sentencesFor,
            )
            // The sentences alone come first; the timeout fails the test if History never takes over.
            service.predictions("I am ").first { it.words.firstOrNull() == "dancing" }
        }
    }

    @Test
    fun withoutADictionaryNewSpeechIsLearnedWithoutRereadingHistory() = runBlocking {
        withServiceScope { scope ->
            val history = History(mutableListOf(SaidText(saidText = "hello world", visibleInHistory = true)))
            var loads = 0
            val service = LocalTextPredictionService(MutableStateFlow("en"), history, {
                loads++
                emptyList()
            }, scope)
            service.predictions("hello ").first { it.words.firstOrNull() == "world" }
            history.add(SaidText(saidText = "good morning", visibleInHistory = true))
            history.reads = 0
            service.refresh()
            service.predictions("good ").first { it.words.firstOrNull() == "morning" }
            while (loads < 2) delay(1)
            delay(50)
            assertEquals(1, history.reads)
        }
    }

    private suspend fun withServiceScope(block: suspend CoroutineScope.(CoroutineScope) -> Unit) =
        withTimeout(5_000) {
            coroutineScope {
                val modelScope = CoroutineScope(coroutineContext + SupervisorJob())
                try {
                    block(modelScope)
                } finally {
                    modelScope.cancel()
                }
            }
        }

    private class History(val items: MutableList<SaidText> = mutableListOf()) : SaidTextRepository {
        var failReads = false
        var reads = 0
        override suspend fun list(): List<SaidText> {
            reads++
            check(!failReads) { "Fixture history unavailable" }
            return items.toList()
        }
        override suspend fun add(item: SaidText): SaidText = item.also { items.add(it) }
        override suspend fun addAll(items: List<SaidText>) { this.items.addAll(items) }
        override suspend fun deleteAll() { items.clear() }
    }
}
