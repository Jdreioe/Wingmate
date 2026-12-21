package io.github.jdreioe.wingmate.infrastructure

import android.content.Context
import com.aptabase.Aptabase
import io.github.jdreioe.wingmate.application.FeatureUsageEventSanitizer
import io.github.jdreioe.wingmate.application.FeatureUsageReporter
import io.github.jdreioe.wingmate.application.PowerSavingPolicy
import io.github.jdreioe.wingmate.application.PowerSavingState
import io.github.jdreioe.wingmate.application.SettingsStateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Sends only user-consented, anonymous feature events to Aptabase. */
class AndroidAptabaseFeatureUsageReporter(
    context: Context,
    private val settingsStateManager: SettingsStateManager,
    appKey: String,
    private val powerSavingState: PowerSavingState? = null,
) : FeatureUsageReporter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val analyticsEnabled = AtomicBoolean(false)
    private val configured = AtomicBoolean(false)

    init {
        if (appKey.isNotBlank()) {
            runCatching {
                Aptabase.instance.initialize(context.applicationContext, appKey.trim())
                configured.set(true)
            }
        }
        scope.launch {
            settingsStateManager.settings.collect { settings ->
                analyticsEnabled.set(settings.featureUsageReportingEnabled)
            }
        }
    }

    override fun setEnabled(enabled: Boolean) {
        analyticsEnabled.set(enabled)
    }

    override fun report(event: String, metadata: Map<String, String>) {
        if (!configured.get() || !analyticsEnabled.get()) return
        if (!PowerSavingPolicy.allowFeatureUsageReporting(powerSavingState?.isPowerSaving?.value == true)) return
        runCatching {
            Aptabase.instance.trackEvent(
                FeatureUsageEventSanitizer.eventName(event),
                FeatureUsageEventSanitizer.props(metadata)
            )
        }
    }
}
