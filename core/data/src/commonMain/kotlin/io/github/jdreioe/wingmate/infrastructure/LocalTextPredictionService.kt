package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.PredictionResult
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.TextPredictionService
import io.github.jdreioe.wingmate.domain.loggingClassName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns one lazily loaded model for all prediction surfaces. Newly spoken Messages are added to
 * the current model, so suggestions stay available. Anything else rebuilds it privately:
 * observers see only seed suggestions (or none) during loading, then a fully trained model.
 * The application scope keeps loading independent of any one screen's lifetime.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalTextPredictionService(
    languages: Flow<String>,
    private val historyRepository: SaidTextRepository,
    private val loadDictionary: suspend (String) -> List<Pair<String, Int>>,
    scope: CoroutineScope,
    private val loadSeedCorpus: (String) -> List<String> = { emptyList() },
) : TextPredictionService {
    /** A new instance per change, so observers predict again even when [model] is reused. */
    private class Trained(
        val model: SimpleNGramPredictionService,
        val language: String,
        val hasDictionary: Boolean,
        /** How often each Message was learned. Repositories return History in different orders. */
        val messageCounts: Map<String, Int>,
    )

    /** The last complete model. Only the [models] transform touches it, one load at a time. */
    private var trained: Trained? = null
    private val refreshes = MutableStateFlow(0L)
    private val models = combine(languages.distinctUntilChanged(), refreshes) { language, _ -> language }
        .transformLatest<String, Trained?> { language ->
            val updated = learnNewMessages(language)
            if (updated != null) {
                emit(updated)
                if (updated.hasDictionary) return@transformLatest
            }
            // Everyday sentences suggest words while the dictionary downloads.
            val seed = loadSeedCorpus(language)
            if (updated == null) {
                val seedModel = SimpleNGramPredictionService().apply { trainSeedCorpus(seed) }
                emit(if (seed.isEmpty()) null else Trained(seedModel, language, hasDictionary = false, emptyMap()))
            }
            val dictionary = try {
                // Unavailable downloads must not prevent local-history predictions.
                withTimeoutOrNull(15_000) { loadDictionary(language) }.orEmpty()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                OperationalLogger.warn("prediction_model.dictionary", "failed", exceptionClass = failure.loggingClassName())
                emptyList()
            }
            // Without anything new, the updated model is already complete.
            if (updated != null && dictionary.isEmpty()) return@transformLatest
            val history = visibleMessages().orEmpty()
            val model = SimpleNGramPredictionService()
            model.setBaseLanguage(dictionary)
            model.trainSeedCorpus(seed)
            model.learn(history)
            emit(Trained(model, language, dictionary.isNotEmpty(), history.countEach()).also { trained = it })
        }
        .stateIn(scope, SharingStarted.Lazily, null)

    /**
     * Adds Messages spoken since the last load to the current model. Null when it must be rebuilt
     * instead: nothing is loaded for [language], History is unreadable, or a Message was removed.
     */
    private suspend fun learnNewMessages(language: String): Trained? {
        val current = trained?.takeIf { it.language == language } ?: return null
        val messages = visibleMessages() ?: return null
        val counts = messages.countEach()
        if (current.messageCounts.any { (message, count) -> (counts[message] ?: 0) < count }) return null
        val added = counts.flatMap { (message, count) -> List(count - (current.messageCounts[message] ?: 0)) { message } }
        // A newer refresh must not separate learning from recording it, or Messages count twice.
        return withContext(NonCancellable) {
            current.model.learn(added)
            Trained(current.model, language, current.hasDictionary, counts).also { trained = it }
        }
    }

    private suspend fun visibleMessages(): List<String>? = try {
        historyRepository.list().filter { it.visibleInHistory }.mapNotNull { it.saidText }
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Exception) {
        OperationalLogger.warn("prediction_model.history", "failed", exceptionClass = failure.loggingClassName())
        null
    }

    private fun List<String>.countEach(): Map<String, Int> = groupingBy { it }.eachCount()

    override fun predictions(context: String, maxWords: Int, maxLetters: Int): Flow<PredictionResult> =
        models.mapLatest { loaded ->
            loaded?.model?.predict(context, maxWords, maxLetters) ?: PredictionResult()
        }.distinctUntilChanged()

    override suspend fun predictionSnapshot(context: String, maxWords: Int, maxLetters: Int): PredictionResult? =
        models.first()?.model?.predict(context, maxWords, maxLetters)

    override fun refresh() {
        refreshes.update { it + 1 }
    }
}
