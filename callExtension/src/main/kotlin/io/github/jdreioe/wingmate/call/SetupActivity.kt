package io.github.jdreioe.wingmate.call

import android.app.Activity
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Shown if the user opens the extension directly (e.g. "Open" after installing). Setup happens in
 * Wingmate, so this only points there.
 */
class SetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = dp(24)
        val wingmateLaunch = WINGMATE_PACKAGES.firstNotNullOfOrNull(packageManager::getLaunchIntentForPackage)

        val message = TextView(this).apply {
            setText(if (wingmateLaunch != null) R.string.setup_open_wingmate else R.string.setup_install_wingmate)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        }
        val openButton = Button(this).apply {
            setText(R.string.open_wingmate)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            minHeight = dp(64)
            setOnClickListener {
                startActivity(wingmateLaunch)
                finish()
            }
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                fitsSystemWindows = true
                setPadding(padding, padding, padding, padding)
                addView(message)
                if (wingmateLaunch != null) {
                    addView(
                        openButton,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                            .apply { topMargin = padding },
                    )
                }
            },
        )
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        val WINGMATE_PACKAGES = listOf("com.hojmoseit.wingmate", "com.hojmoseit.wingmate.dev")
    }
}
