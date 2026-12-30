package io.github.jdreioe.wingmate.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.withWording
import io.github.jdreioe.wingmate.domain.withoutWording
import org.junit.Rule
import org.junit.Test

class PersonalWordingsPageTest {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aSavedWordingCanBeEditedAndForgotten() {
        var settings by mutableStateOf(Settings().withWording("me tea", "Tea, please"))
        composeRule.setContent {
            AppTheme {
                PersonalWordingsPage(
                    wordings = settings.personalWordings,
                    onSave = { selection, wording -> settings = settings.withWording(selection, wording) },
                    onForget = { settings = settings.withoutWording(it) },
                )
            }
        }

        composeRule.onNodeWithText("Tea, please").performClick()
        composeRule.onNode(hasSetTextAction()).performTextClearance()
        composeRule.onNodeWithText(context.getString(R.string.common_save)).assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("I would love some tea")
        composeRule.onNodeWithText(context.getString(R.string.common_save)).performClick()

        composeRule.onNodeWithText("I would love some tea").assertIsDisplayed().performClick()
        composeRule.onNodeWithText(context.getString(R.string.wording_forget)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.wording_empty)).assertIsDisplayed()
    }
}
