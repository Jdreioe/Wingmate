package io.github.jdreioe.wingmate.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.domain.Message
import io.github.jdreioe.wingmate.domain.MessagePart
import io.github.jdreioe.wingmate.domain.MessagePartSource
import io.github.jdreioe.wingmate.domain.ScreenWord
import io.github.jdreioe.wingmate.domain.obf.MessageBarAction
import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ScreensMessageBarAndChromeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun choosingATenseReplacesTheSelectedWordAndKeepsTheOriginalAvailable() {
        val word = ScreenWord("gå", WordType.Verb, "da")
        val source = MessagePartSource.ScreenButton("screen", "page", "walk", word)
        var message by mutableStateOf(Message(listOf(MessagePart("Jeg"), MessagePart(" går", source = source))))
        composeRule.setContent {
            AppTheme {
                ScreenWordForms(message) { last, form -> message = message.selectWordForm(last, form) }
            }
        }

        composeRule.onNodeWithText("går").assertIsSelected()
        composeRule.onNodeWithText("gik").performClick().assertIsSelected()
        composeRule.runOnIdle { assertEquals("Jeg gik", message.spokenText) }
        composeRule.onNodeWithText("gå").performClick()
        composeRule.runOnIdle { assertEquals("Jeg gå", message.spokenText) }
    }

    @Test
    fun aNewWordStartsAtItsOriginalFormAfterScrollingToALaterChoice() {
        val verb = ScreenWord("be", WordType.Verb, "en")
        val adjective = ScreenWord("tired", WordType.Descriptor, "en")
        fun part(word: ScreenWord) = MessagePart(
            word.base, source = MessagePartSource.ScreenButton("screen", "page", word.base, word)
        )
        var message by mutableStateOf(Message(listOf(part(verb))))
        composeRule.setContent {
            AppTheme {
                Box(Modifier.width(150.dp)) {
                    ScreenWordForms(message) { last, form -> message = message.selectWordForm(last, form) }
                }
            }
        }

        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(verb.forms.lastIndex)
        composeRule.onNodeWithText("been").performClick().assertIsSelected().assertIsDisplayed()
        composeRule.runOnIdle { message = message.appendPart(part(adjective), spellingMode = false) }
        composeRule.onNodeWithText("tired").assertIsDisplayed().assertIsSelected()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(adjective.forms.lastIndex)
        composeRule.onNodeWithText("most tired").performClick().assertIsSelected().assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals("been most tired", message.spokenText)
            message = message.appendPart(part(adjective), spellingMode = false)
        }
        composeRule.onNodeWithText("tired").assertIsDisplayed().assertIsSelected()
    }

    @Test
    fun tappingMessageChipRepeatsPartAndRemoveButtonDeletesIt() {
        val spoken = mutableListOf<Int>()
        val removed = mutableListOf<Int>()
        composeRule.setContent {
            AppTheme {
                ScreensMessageBar(
                    parts = listOf(
                        ScreensMessagePartItem(index = 0, title = "Hello"),
                        ScreensMessagePartItem(index = 1, title = "Water"),
                    ),
                    messageText = "Hello Water",
                    editable = false,
                    selectOnTouchDown = false,
                    onSpeakPart = { spoken += it },
                    onRemovePart = { removed += it },
                )
            }
        }

        composeRule.onNodeWithText("Water").performClick()
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.screens_message_bar_remove_part))[0]
            .performClick()

        composeRule.runOnIdle {
            assertEquals(listOf(1), spoken)
            assertEquals(listOf(0), removed)
        }
    }

    @Test
    fun messageBarActionSquareRunsConfiguredActionsAndEditsInPlace() {
        val events = mutableListOf<String>()
        var actions by mutableStateOf(listOf(MessageBarAction.Speak, MessageBarAction.Hold))
        var editing by mutableStateOf(false)
        composeRule.setContent {
            AppTheme {
                ScreensMessageBarActionSquare(
                    actions = actions,
                    editing = editing,
                    hasMessage = true,
                    isSpeaking = false,
                    isHolding = false,
                    selectOnTouchDown = false,
                    onSpeak = { events += "speak" },
                    onStopSpeech = { events += "stop" },
                    onHold = { events += "hold" },
                    onDeleteLast = { events += "delete" },
                    onClear = { events += "clear" },
                    onActionsChanged = { actions = it },
                )
            }
        }

        composeRule.onNodeWithTag("message-bar-action-speak").performClick()
        composeRule.onNodeWithTag("message-bar-action-hold").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("speak", "hold"), events)
            editing = true
        }

        composeRule.onNodeWithTag("add-message-bar-action").assertIsDisplayed().performClick()
        composeRule.onNodeWithText(context.getString(R.string.screens_message_bar_delete_last)).performClick()
        composeRule.runOnIdle {
            assertEquals(
                listOf(MessageBarAction.Speak, MessageBarAction.Hold, MessageBarAction.DeleteLast),
                actions,
            )
        }
    }

    @Test
    fun holdingSpeakChoosesTheOutputWithoutSpeakingEvenBeforeComposing() {
        val events = mutableListOf<String>()
        var hasMessage by mutableStateOf(true)
        composeRule.setContent {
            AppTheme {
                CompositionLocalProvider(
                    LocalSpeechOutputPicker provides SpeechOutputPicker("Automatic") { events += "output" },
                ) {
                    ScreensMessageBarActionSquare(
                        actions = listOf(MessageBarAction.Speak),
                        editing = false,
                        hasMessage = hasMessage,
                        isSpeaking = false,
                        isHolding = false,
                        selectOnTouchDown = false,
                        onSpeak = { events += "speak" },
                        onStopSpeech = {},
                        onHold = {},
                        onDeleteLast = {},
                        onClear = {},
                    )
                }
            }
        }
        val speak = composeRule.onNodeWithTag("message-bar-action-speak")

        speak.performTouchInput { longClick(durationMillis = 600) }
        composeRule.runOnIdle { assertEquals("a slow press still speaks", listOf("speak"), events) }

        speak.performTouchInput { longClick(durationMillis = 1_200) }
        composeRule.runOnIdle {
            assertEquals(listOf("speak", "output"), events)
            hasMessage = false
        }

        speak.performTouchInput { longClick(durationMillis = 1_200) }
        composeRule.runOnIdle { assertEquals(listOf("speak", "output", "output"), events) }
    }

    @Test
    fun editHeaderAndSelectedFieldTrashBadgeForwardCanvasActions() {
        var selectedBoardId by mutableStateOf("home")
        var addedPage = false
        var finished = false
        val removedCells = mutableListOf<Pair<Int, Int>>()
        val boards = listOf(
            ObfBoard(format = "open-board-0.1", id = "home", name = "Home"),
            ObfBoard(format = "open-board-0.1", id = "food", name = "Food"),
        )
        val gridBoard = ObfBoard(
            format = "open-board-0.1",
            id = "home",
            name = "Home",
            buttons = listOf(ObfButton(id = "yes", label = "Yes")),
            grid = ObfGrid(1, 2, listOf(listOf("yes", null))),
        )

        composeRule.setContent {
            AppTheme {
                androidx.compose.foundation.layout.Column {
                    ScreensEditHeader(
                        screenName = "Core",
                        boards = boards,
                        selectedBoardId = selectedBoardId,
                        rootBoardId = "home",
                        canResizePage = true,
                        canUndo = false,
                        onLeave = {},
                        onRenameScreen = {},
                        onOpenScreenSettings = {},
                        onSelectBoard = { selectedBoardId = it },
                        onOpenPageSettings = {},
                        onResizePage = {},
                        onSetRootPage = {},
                        onDeletePage = {},
                        onAddPage = { addedPage = true },
                        onUndo = {},
                        onFinish = { finished = true },
                    )
                    ObfBoardContent(
                        state = ObfBoardUiState(
                            board = gridBoard,
                            isEditMode = true,
                            showMessageBar = false,
                            selectedFieldAnchor = 0 to 0,
                        ),
                        onButtonClick = {},
                        onRemoveField = { r, c -> removedCells += r to c },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("edit-page-chip-food").performClick()
        composeRule.onNodeWithTag("screens-edit-add-page").performClick()
        composeRule.onNodeWithTag("selected-field-remove").performClick()
        composeRule.onNodeWithTag("screens-edit-done").performClick()

        composeRule.runOnIdle {
            assertEquals("food", selectedBoardId)
            assertTrue(addedPage)
            assertEquals(listOf(0 to 0), removedCells)
            assertTrue(finished)
        }
    }
}
