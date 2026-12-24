package io.github.jdreioe.wingmate

import io.github.jdreioe.wingmate.application.TypingScreenProjector
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.StartupMode
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartupPreloadTest {
    private val vocabulary = TypingVocabulary(TypingScreenProjector.defaultTemplate(3), emptyList(), emptyList())
    private val warmed = mutableListOf<String>()

    private fun TestScope.preload(
        settings: Settings,
        loadTyping: suspend (Settings) -> TypingVocabulary = { vocabulary },
        warmScreen: suspend (String) -> Unit = { warmed += it },
    ) = StartupPreload(
        scope = backgroundScope,
        loadStartup = { StartupLoadState.Ready(settings, selectedVoice = null) },
        loadTyping = loadTyping,
        warmScreen = warmScreen,
    ).also { it.start() }

    @Test
    fun `typing startup has its whole vocabulary once startup is known, handed out once`() = runTest {
        val preload = preload(Settings(welcomeFlowCompleted = true))

        assertTrue(preload.takeStartup()?.await() is StartupLoadState.Ready)
        assertEquals(vocabulary, preload.takeTyping())

        // A later Activity, Retry or restore must read storage again.
        assertNull(preload.takeStartup())
        assertNull(preload.takeTyping())
    }

    @Test
    fun `a failed vocabulary read is left to the Typing Screen, which can retry it`() = runTest {
        val preload = preload(Settings(welcomeFlowCompleted = true), loadTyping = { throw IOException() })

        assertTrue(preload.takeStartup()?.await() is StartupLoadState.Ready)
        assertNull(preload.takeTyping())
    }

    @Test
    fun `only the chosen Screen is warmed, without holding up startup`() = runTest {
        val settings = Settings(
            welcomeFlowCompleted = true, startupMode = StartupMode.Screens, startupBoardSetId = "core",
        )
        val release = CompletableDeferred<Unit>()
        val preload = preload(settings, warmScreen = { release.await(); warmed += it })

        assertNotNull(preload.takeStartup()?.await())
        assertTrue(warmed.isEmpty())
        assertNull(preload.takeTyping())

        release.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(listOf("core"), warmed)
    }

    @Test
    fun `setup needs no vocabulary`() = runTest {
        val preload = preload(Settings(), loadTyping = { error("not needed") })

        preload.takeStartup()?.await()

        assertNull(preload.takeTyping())
    }

    @Test
    fun `background work waits for the first screen, but not forever`() = runTest {
        val shown = preload(Settings())
        val neverShown = preload(Settings())
        var afterShown = false
        var afterTimeout = false
        shown.afterContent { afterShown = true }
        neverShown.afterContent { afterTimeout = true }
        runCurrent()
        assertFalse(afterShown || afterTimeout)

        shown.markContentReady()
        runCurrent()
        assertTrue(shown.isContentReady)
        assertTrue(afterShown)
        assertFalse(afterTimeout)

        advanceTimeBy(5_001)
        assertTrue(afterTimeout)
    }
}
