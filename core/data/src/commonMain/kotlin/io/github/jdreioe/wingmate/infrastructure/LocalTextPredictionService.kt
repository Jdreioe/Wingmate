package io.github.jdreioe.wingmate.infrastructure

import io.github.jdreioe.wingmate.domain.OperationalLogger
import io.github.jdreioe.wingmate.domain.PredictionResult
import io.github.jdreioe.wingmate.domain.SaidTextRepository
import io.github.jdreioe.wingmate.domain.TextPredictionService
import io.github.jdreioe.wingmate.domain.loggingClassName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns one lazily loaded model for all prediction surfaces. Rebuilds are private:
 * observers see empty suggestions during loading, then a fully trained model.
 * The application scope keeps loading independent of any one screen's lifetime.
 *
 * Prediction learning from spoken History is gated by [learningEnabled] independently of
 * History visibility, and optional symbol-assisted predictions attach local vocabulary
 * symbols when [symbolAssisted] is enabled.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalTextPredictionService(
    languages: Flow<String>,
    private val historyRepository: SaidTextRepository,
    private val loadDictionary: suspend (String) -> List<Pair<String, Int>>,
    scope: CoroutineScope,
    learningEnabled: Flow<Boolean> = flowOf(true),
    symbolAssisted: Flow<Boolean> = flowOf(false),
    private val loadSymbolVocabulary: suspend () -> Map<String, String> = { emptyMap() },
    private val loadSeedCorpus: (String) -> List<String> = { emptyList() },
) : TextPredictionService {
    private data class ModelConfig(
        val language: String,
        val learningEnabled: Boolean,
        val symbolAssisted: Boolean,
    )

    private data class LoadedModel(
        val engine: SimpleNGramPredictionService,
        val symbolVocabulary: Map<String, String>,
    ) {
        suspend fun predict(context: String, maxWords: Int, maxLetters: Int): PredictionResult {
            val result = engine.predict(context, maxWords, maxLetters)
            if (symbolVocabulary.isEmpty()) return result
            val symbols = result.words.mapNotNull { word -> symbolVocabulary[word.lowercase()]?.let { word to it } }
            return result.copy(wordSymbols = symbols.toMap())
        }
    }

    private val refreshes = MutableStateFlow(0L)
    private val models = combine(
        languages.distinctUntilChanged(),
        learningEnabled.distinctUntilChanged(),
        symbolAssisted.distinctUntilChanged(),
        refreshes,
    ) { language, learning, symbols, _ ->
        ModelConfig(language, learning, symbols)
    }
        .transformLatest<ModelConfig, LoadedModel?> { config ->
            emit(null)
            val dictionary = try {
                // Unavailable downloads must not prevent offline seed or local-history predictions.
                withTimeoutOrNull(15_000) { loadDictionary(config.language) }.orEmpty()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                OperationalLogger.warn("prediction_model.dictionary", "failed", exceptionClass = failure.loggingClassName())
                emptyList()
            }
            val history = if (config.learningEnabled) {
                try {
                    historyRepository.list().filter { it.visibleInHistory }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    OperationalLogger.warn("prediction_model.history", "failed", exceptionClass = failure.loggingClassName())
                    emptyList()
                }
            } else {
                emptyList()
            }
            val symbols = if (config.symbolAssisted) {
                try {
                    loadSymbolVocabulary()
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    OperationalLogger.warn("prediction_model.symbols", "failed", exceptionClass = failure.loggingClassName())
                    emptyMap()
                }
            } else {
                emptyMap()
            }
            val model = SimpleNGramPredictionService()
            model.setBaseLanguage(dictionary)
            val seed = loadSeedCorpus(config.language)
            if (seed.isNotEmpty()) {
                model.trainSeedCorpus(seed)
            }
            model.train(history, clear = false)
            emit(LoadedModel(model, symbols))
        }
        .stateIn(scope, SharingStarted.Lazily, null)

    override fun predictions(context: String, maxWords: Int, maxLetters: Int): Flow<PredictionResult> =
        models.mapLatest { model ->
            model?.predict(context, maxWords, maxLetters) ?: PredictionResult()
        }.distinctUntilChanged()

    override suspend fun predictionSnapshot(context: String, maxWords: Int, maxLetters: Int): PredictionResult? =
        models.first()?.predict(context, maxWords, maxLetters)

    override fun refresh() {
        refreshes.update { it + 1 }
    }
}
