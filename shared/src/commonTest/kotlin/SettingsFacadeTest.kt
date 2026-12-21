import io.github.jdreioe.wingmate.application.DefaultEditingAccessStore
import io.github.jdreioe.wingmate.application.EditingAccessController
import io.github.jdreioe.wingmate.application.FeatureUsageReporter
import io.github.jdreioe.wingmate.application.InMemorySecureEditingCredentialStorage
import io.github.jdreioe.wingmate.application.NativeFailure
import io.github.jdreioe.wingmate.application.NativeFailureKind
import io.github.jdreioe.wingmate.application.PowerSavingState
import io.github.jdreioe.wingmate.application.SettingsFacade
import io.github.jdreioe.wingmate.application.SettingsUseCase
import io.github.jdreioe.wingmate.domain.AacLogger
import io.github.jdreioe.wingmate.domain.PointerEmphasisStyle
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.SettingsRepository
import io.github.jdreioe.wingmate.domain.SpeechPolicy
import io.github.jdreioe.wingmate.domain.StartupMode
import io.github.jdreioe.wingmate.domain.WordTypeColorScheme
import io.github.jdreioe.wingmate.infrastructure.InMemorySettingsRepository
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsFacadeTest {
    @Test
    fun gridColumnsAreClampedToSupportedRange() = runBlocking {
        val facade = facade()

        facade.updateGridColumns(10)
        facade.updateGridColumns(0)

        assertEquals(1, facade.getSettings().gridColumns)
    }

    @Test
    fun timingSettingsAreClampedToUpperBounds() = runBlocking {
        val facade = facade()

        facade.updateHoldToSelectMillis(10_000)
        facade.updateDwellToSelectMillis(60_000)
        facade.updateDwellRearmDelayMillis(10_000)
        facade.updateSelectionDebounceMillis(60_000)

        assertEquals(2_000, facade.getSettings().holdToSelectMillis)
        assertEquals(5_000, facade.getSettings().dwellToSelectMillis)
        assertEquals(500, facade.getSettings().dwellRearmDelayMillis)
        assertEquals(1_000, facade.getSettings().selectionDebounceMillis)

        facade.updateDwellRearmDelayMillis(-50)
        assertEquals(0, facade.getSettings().dwellRearmDelayMillis)
    }

    @Test
    fun touchDownAndTouchExitAreMutuallyExclusiveWhenEnabled() = runBlocking {
        val facade = facade()

        facade.updateSelectOnTouchDown(true)
        assertTrue(facade.getSettings().selectOnTouchDown)
        assertFalse(facade.getSettings().selectOnTouchExit)

        facade.updateSelectOnTouchExit(true)
        assertTrue(facade.getSettings().selectOnTouchExit)
        assertFalse(facade.getSettings().selectOnTouchDown)

        facade.updateSelectOnTouchDown(true)
        assertTrue(facade.getSettings().selectOnTouchDown)
        assertFalse(facade.getSettings().selectOnTouchExit)

        facade.updateSelectOnTouchDown(false)
        assertFalse(facade.getSettings().selectOnTouchDown)
        assertFalse(facade.getSettings().selectOnTouchExit)
    }

    @Test
    fun invalidEnumNamesAreRejectedAndKeepSavedSettings() = runBlocking {
        val facade = facade()
        facade.updateWordTypeColorScheme(WordTypeColorScheme.Fitzgerald.name)
        facade.updateSpeechPolicy(SpeechPolicy.SentenceOnly.name)
        facade.updatePointerEmphasis(PointerEmphasisStyle.Ring.name, scale = 2f)

        val failures = listOf(
            assertFailsWith<NativeFailure> { facade.updateWordTypeColorScheme("not-a-scheme") },
            assertFailsWith<NativeFailure> { facade.updateSpeechPolicy("not-a-policy") },
            assertFailsWith<NativeFailure> { facade.updatePointerEmphasis("not-a-style", scale = 3f) },
        )

        assertEquals(List(3) { NativeFailureKind.Validation }, failures.map { it.kind })
        val settings = facade.getSettings()
        assertEquals(WordTypeColorScheme.Fitzgerald, settings.wordTypeColorScheme)
        assertEquals(SpeechPolicy.SentenceOnly, settings.speechPolicy)
        assertEquals(PointerEmphasisStyle.Ring, settings.pointerEmphasisStyle)
        assertEquals(2f, settings.pointerEmphasisScale)
    }

    @Test
    fun validPointerEmphasisIsAppliedWithScaleClamped() = runBlocking {
        val facade = facade()

        facade.updatePointerEmphasis(PointerEmphasisStyle.Outline.name, scale = 9f)
        assertEquals(PointerEmphasisStyle.Outline, facade.getSettings().pointerEmphasisStyle)
        assertEquals(3f, facade.getSettings().pointerEmphasisScale)

        facade.updatePointerEmphasis(PointerEmphasisStyle.Ring.name, scale = 0f)
        assertEquals(1f, facade.getSettings().pointerEmphasisScale)
    }

    @Test
    fun validWordTypeColorSchemeIsApplied() = runBlocking {
        val facade = facade()

        facade.updateWordTypeColorScheme(WordTypeColorScheme.Fitzgerald.name)

        assertEquals(WordTypeColorScheme.Fitzgerald, facade.getSettings().wordTypeColorScheme)
    }

    @Test
    fun speechPolicySpeaksSelectionHonorsPolicyAndActivationBehavior() {
        val facade = facade()

        assertTrue(facade.speechPolicySpeaksSelection("Immediate", "SpeakAndAdd"))
        assertTrue(facade.speechPolicySpeaksSelection("Immediate", "SpeakOnly"))
        assertFalse(facade.speechPolicySpeaksSelection("Immediate", "AddOnly"))
        assertFalse(facade.speechPolicySpeaksSelection("SentenceOnly", "SpeakAndAdd"))
        assertTrue(facade.speechPolicySpeaksSelection("not-a-policy", "SpeakAndAdd"))
    }

    @Test
    fun startupModeTogglesAndReadsBackAsScreens() = runBlocking {
        val facade = facade()

        assertFalse(facade.iosSettingsFlags().startupUsesScreens)

        facade.updateStartupUsesScreens(true)

        assertEquals(StartupMode.Screens, facade.getSettings().startupMode)
        assertTrue(facade.iosSettingsFlags().startupUsesScreens)
    }

    @Test
    fun featureReportersAreToggledWithTheirSettings() = runBlocking {
        val logger = RecordingAacLogger()
        val reporter = RecordingFeatureUsageReporter()
        val facade = facade(logger = logger, reporter = reporter)

        facade.updateUsageLoggingEnabled(true)
        facade.updateFeatureUsageReportingEnabled(true)

        assertEquals(listOf(true), logger.setEnabledCalls)
        assertEquals(listOf(true), reporter.setEnabledCalls)
        assertTrue(facade.getSettings().usageLoggingEnabled)
        assertTrue(facade.getSettings().featureUsageReportingEnabled)
    }

    @Test
    fun storageFailureIsRetryableAndCancellationStaysCancellation() = runBlocking {
        val broken = facade(settings = FailingSettingsRepository(RuntimeException("phrase: I need my inhaler")))
        val cancelled = facade(settings = FailingSettingsRepository(CancellationException("left")))

        val failure = assertFailsWith<NativeFailure> { broken.updateShowLabels(false) }
        assertFailsWith<CancellationException> { cancelled.updateShowLabels(false) }

        assertEquals(NativeFailureKind.Persistence, failure.kind)
        assertTrue(failure.isRetryable)
        assertEquals("Persistence", failure.message)
    }

    @Test
    fun routeAuditoryPreviewToHeadphonesTogglesAndPersists() = runBlocking {
        val facade = facade()

        assertFalse(facade.getSettings().routeAuditoryPreviewToHeadphones)

        facade.updateRouteAuditoryPreviewToHeadphones(true)
        assertTrue(facade.getSettings().routeAuditoryPreviewToHeadphones)

        facade.updateRouteAuditoryPreviewToHeadphones(false)
        assertFalse(facade.getSettings().routeAuditoryPreviewToHeadphones)
    }

    @Test
    fun userNameIsTrimmedAndPersisted() = runBlocking {
        val facade = facade()

        assertEquals("", facade.getSettings().userName)

        facade.updateUserName("  Alex  ")
        assertEquals("Alex", facade.getSettings().userName)

        facade.updateUserName("   ")
        assertEquals("", facade.getSettings().userName)
    }

    @Test
    fun editingAccessCodeIsRejectedWhenMalformedOrStillLocked() = runBlocking {
        val facade = facade()

        val malformed = assertFailsWith<NativeFailure> { facade.configureEditingAccess("12a") }
        facade.configureEditingAccess("1234")
        facade.lockEditingAccess()
        val locked = assertFailsWith<NativeFailure> { facade.configureEditingAccess("5678") }

        assertEquals(NativeFailureKind.Validation, malformed.kind)
        assertEquals(NativeFailureKind.Validation, locked.kind)
        assertTrue(facade.unlockEditing("1234"))
    }

    @Test
    fun powerSavingOptimizationsSettingPersistsAndControlsPowerSavingState() = runBlocking {
        val powerState = PowerSavingState(initialPowerSaving = true, initialOptimizationsEnabled = true)
        val facade = facade(powerSavingState = powerState)

        assertTrue(facade.getSettings().powerSavingOptimizationsEnabled)
        assertTrue(powerState.isPowerSaving.value)

        facade.updatePowerSavingOptimizationsEnabled(false)
        assertFalse(facade.getSettings().powerSavingOptimizationsEnabled)
        assertFalse(powerState.isPowerSaving.value)

        facade.updatePowerSavingOptimizationsEnabled(true)
        assertTrue(facade.getSettings().powerSavingOptimizationsEnabled)
        assertTrue(powerState.isPowerSaving.value)
    }

    private fun facade(
        settings: SettingsRepository = InMemorySettingsRepository(),
        logger: AacLogger = RecordingAacLogger(),
        reporter: FeatureUsageReporter = RecordingFeatureUsageReporter(),
        powerSavingState: PowerSavingState? = null,
    ): SettingsFacade = SettingsFacade(
        settingsUseCase = SettingsUseCase(settings),
        editingAccess = EditingAccessController(
            DefaultEditingAccessStore(InMemorySecureEditingCredentialStorage())
        ),
        aacLogger = logger,
        featureUsageReporter = reporter,
        powerSavingState = powerSavingState,
    )

    private class FailingSettingsRepository(private val failure: Exception) : SettingsRepository {
        override suspend fun get(): Settings = throw failure
        override suspend fun update(settings: Settings): Settings = throw failure
    }

    private class RecordingAacLogger : AacLogger {
        val setEnabledCalls = mutableListOf<Boolean>()
        override fun logButtonClick(label: String, boardId: String?, phraseId: String?) = Unit
        override fun logSentenceSpeak(sentence: String) = Unit
        override fun setEnabled(enabled: Boolean) {
            setEnabledCalls += enabled
        }
    }

    private class RecordingFeatureUsageReporter : FeatureUsageReporter {
        val setEnabledCalls = mutableListOf<Boolean>()
        override fun setEnabled(enabled: Boolean) {
            setEnabledCalls += enabled
        }
        override fun report(event: String, metadata: Map<String, String>) = Unit
    }
}