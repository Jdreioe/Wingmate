package io.github.jdreioe.wingmate

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import io.github.jdreioe.wingmate.domain.CategoryItem
import io.github.jdreioe.wingmate.domain.Phrase
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.StartupMode
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.getKoin

/** Everything the Typing Screen shows first. */
internal data class TypingVocabulary(
    val template: BoardSetGraph,
    val phrases: List<Phrase>,
    val categories: List<CategoryItem>,
)

/**
 * Reads what the first screen shows while Android is still creating the Activity, so the first
 * frame can be that screen instead of a spinner followed by a half-empty one.
 *
 * Each result is handed out once, to the launch that asked for it. Everything later (another
 * Activity, Retry, a restored Backup) reads storage again and never sees a stale copy.
 */
internal class StartupPreload(
    private val scope: CoroutineScope,
    private val loadStartup: suspend () -> StartupLoadState,
    private val loadTyping: suspend (Settings) -> TypingVocabulary,
    /** Brings the startup Screen's Pages into the repository's memory. */
    private val warmScreen: suspend (boardSetId: String) -> Unit,
) {
    private val startup = AtomicReference<Deferred<StartupLoadState>?>(null)
    private val typing = AtomicReference<TypingVocabulary?>(null)
    private val contentShown = CompletableDeferred<Unit>()

    /** True once the first screen can be used, or its failure is shown. */
    val isContentReady: Boolean get() = contentShown.isCompleted

    fun start() {
        startup.set(
            scope.async {
                loadStartup().also { loaded ->
                    if (loaded is StartupLoadState.Ready) preloadFirstScreen(loaded)
                }
            }
        )
    }

    private suspend fun preloadFirstScreen(loaded: StartupLoadState.Ready) {
        if (needsWelcome(loaded.settings, loaded.selectedVoice != null)) return
        when (loaded.settings.startupMode) {
            // A failure is not kept: the Typing Screen reads again and reports it itself.
            StartupMode.Keyboard -> typing.set(optional { loadTyping(loaded.settings) })
            // Not awaited: the workspace shows its own progress if a large Screen takes longer.
            StartupMode.Screens -> loaded.settings.startupBoardSetId?.let { id ->
                scope.launch { optional { warmScreen(id) } }
            }
        }
    }

    /** The load begun with the process, or null when it was already used. */
    fun takeStartup(): Deferred<StartupLoadState>? = startup.getAndSet(null)

    fun takeTyping(): TypingVocabulary? = typing.getAndSet(null)

    fun markContentReady() {
        contentShown.complete(Unit)
    }

    /**
     * Runs [work] that nothing on the first screen needs once that screen shows, so it does not
     * compete with it. Runs anyway if the app was started without showing one.
     */
    fun afterContent(work: suspend () -> Unit) {
        scope.launch {
            withTimeoutOrNull(MAX_DEFERRAL_MILLIS) { contentShown.await() }
            optional { work() }
        }
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        coroutineScope { block() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val MAX_DEFERRAL_MILLIS = 5_000L
    }
}

/**
 * Ends the launch once [ready]: the first screen replaces the splash, background work held back
 * by [StartupPreload.afterContent] starts, and Android records the launch time ("Fully drawn").
 */
@Composable
internal fun LaunchCompleteWhen(ready: Boolean) {
    ReportDrawnWhen { ready }
    val koin = getKoin()
    val preload = remember(koin) { koin.getOrNull<StartupPreload>() }
    if (ready) SideEffect { preload?.markContentReady() }
}
