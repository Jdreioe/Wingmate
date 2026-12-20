package io.github.jdreioe.wingmate.domain.obf

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlternateButtonActionsTest {

    @Test
    fun assignEditAndRemoveAlternateActions_preservesPrimaryButtonFields() {
        val primary = ObfButton(
            id = "btn-eat",
            label = "Eat",
            vocalization = "eat",
            locale = "en-US",
            imageId = "img-eat",
            soundId = "snd-eat",
            backgroundColor = "#A5D6A7",
            action = ":speak",
        )

        val withDoubleTap = primary.withAlternateAction(
            AlternateButtonAction(
                trigger = ButtonActionTrigger.DoubleTap,
                label = "More food",
                vocalization = "I want more food",
            )
        )
        assertEquals("Eat", withDoubleTap.label)
        assertEquals("eat", withDoubleTap.vocalization)
        assertEquals("en-US", withDoubleTap.locale)
        assertEquals("img-eat", withDoubleTap.imageId)
        assertEquals("snd-eat", withDoubleTap.soundId)
        assertEquals("#A5D6A7", withDoubleTap.backgroundColor)
        assertEquals(":speak", withDoubleTap.action)
        assertEquals(1, withDoubleTap.alternateActions.size)
        assertEquals("I want more food", withDoubleTap.alternateAction(ButtonActionTrigger.DoubleTap)?.vocalization)

        val withHoldToo = withDoubleTap.withAlternateAction(
            AlternateButtonAction(
                trigger = ButtonActionTrigger.Hold,
                loadBoard = ObfLoadBoard(id = "board-food", name = "Food"),
            )
        )
        assertEquals(
            listOf(ButtonActionTrigger.DoubleTap, ButtonActionTrigger.Hold),
            withHoldToo.alternateActions.map { it.trigger },
        )

        val withoutDoubleTap = withHoldToo.withoutAlternateAction(ButtonActionTrigger.DoubleTap)
        assertNull(withoutDoubleTap.alternateAction(ButtonActionTrigger.DoubleTap))
        assertEquals("board-food", withoutDoubleTap.alternateAction(ButtonActionTrigger.Hold)?.loadBoard?.id)
        assertEquals("Eat", withoutDoubleTap.label)
        assertEquals(":speak", withoutDoubleTap.action)

        val cleared = withoutDoubleTap.withoutAlternateAction(ButtonActionTrigger.Hold)
        assertTrue(cleared.alternateActions.isEmpty())
        assertFalse(OBF_ALTERNATE_ACTIONS_EXTENSION in cleared.extensions)
        assertEquals(primary, cleared)
    }

    @Test
    fun lenientTriggerAliasesAndMalformedEntries_areHandledSafely() {
        val button = ObfButton(
            id = "b1",
            label = "Help",
            extensions = mapOf(
                OBF_ALTERNATE_ACTIONS_EXTENSION to JsonArray(
                    listOf(
                        JsonPrimitive("not-an-object"),
                        JsonObject(mapOf("trigger" to JsonPrimitive("unknown_gesture"), "action" to JsonPrimitive(":clear"))),
                        JsonObject(mapOf("trigger" to JsonPrimitive("double_click"), "vocalization" to JsonPrimitive("Help right now"))),
                        JsonObject(mapOf("trigger" to JsonPrimitive("long_press"), "action" to JsonPrimitive(":home"))),
                        JsonObject(mapOf("trigger" to JsonPrimitive("right_click"), "actions" to JsonArray(listOf(JsonPrimitive(":speak"), JsonPrimitive(":clear"))))),
                    )
                )
            )
        )

        assertEquals(
            listOf(ButtonActionTrigger.DoubleTap, ButtonActionTrigger.Hold, ButtonActionTrigger.SecondaryClick),
            button.alternateActions.map { it.trigger },
        )
        assertEquals("Help right now", button.alternateAction(ButtonActionTrigger.DoubleTap)?.vocalization)
        assertEquals(listOf(":home"), button.alternateAction(ButtonActionTrigger.Hold)?.resolvedActions())
        assertEquals(
            listOf(":speak", ":clear"),
            button.alternateAction(ButtonActionTrigger.SecondaryClick)?.resolvedActions(),
        )
    }

    @Test
    fun asEffectiveButtonForSlot_projectsAlternateWithoutPrimarySound() {
        val button = ObfButton(
            id = "b1",
            label = "Yes",
            vocalization = "yes",
            locale = "en-US",
            soundId = "snd-1",
        ).withAlternateAction(
            AlternateButtonAction(
                trigger = ButtonActionTrigger.DoubleTap,
                vocalization = "Yes, please!",
            )
        )

        val primaryEffective = button.asEffectiveButtonForSlot(ButtonActionSlot.Primary)
        assertEquals("snd-1", primaryEffective?.soundId)
        assertEquals("yes", primaryEffective?.vocalization)

        val altEffective = button.asEffectiveButtonForSlot(ButtonActionSlot.Alternate(ButtonActionTrigger.DoubleTap))
        assertNotNull(altEffective)
        assertNull(altEffective.soundId)
        assertEquals("Yes, please!", altEffective.vocalization)
        assertEquals("en-US", altEffective.locale)

        assertNull(button.asEffectiveButtonForSlot(ButtonActionSlot.Alternate(ButtonActionTrigger.TripleTap)))
    }

    @Test
    fun updateDraftCell_preservesUpdatesAndRemovesAlternateActions() {
        val home = ObfBoard(
            format = "open-board-0.1",
            id = "home",
            name = "Home",
            buttons = listOf(ObfButton(id = "b1", label = "Eat")),
            grid = ObfGrid(rows = 1, columns = 1, order = listOf(listOf("b1"))),
        )
        val food = ObfBoard(
            format = "open-board-0.1",
            id = "food",
            name = "Food",
            grid = ObfGrid(rows = 1, columns = 1, order = listOf(listOf(null))),
        )
        val graph = BoardSetGraph(
            boardSet = ObfBoardSet(
                id = "set-1",
                name = "Core",
                rootBoardId = "home",
                boardIds = listOf("home", "food"),
                createdAt = 1L,
                updatedAt = 1L,
            ),
            boards = listOf(home, food),
        )

        val assigned = updateDraftCell(
            graph = graph,
            boardId = "home",
            row = 0,
            column = 0,
            label = "Eat",
            vocalization = "eat",
            imageUrl = null,
            backgroundColor = null,
            language = null,
            linkedBoardId = null,
            alternateActions = listOf(
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.Hold,
                    loadBoard = ObfLoadBoard(id = "food"),
                )
            ),
        )
        val savedButton = assigned.boardsById.getValue("home").buttons.single()
        assertEquals("food", savedButton.alternateAction(ButtonActionTrigger.Hold)?.loadBoard?.id)
        assertEquals("Food", savedButton.alternateAction(ButtonActionTrigger.Hold)?.loadBoard?.name)

        // Updating primary text without passing alternateActions preserves existing alternates.
        val preserved = updateDraftCell(
            graph = assigned,
            boardId = "home",
            row = 0,
            column = 0,
            label = "Eating",
            vocalization = "eating",
            imageUrl = null,
            backgroundColor = null,
            language = null,
            linkedBoardId = null,
        )
        assertEquals(
            "food",
            preserved.boardsById.getValue("home").buttons.single().alternateAction(ButtonActionTrigger.Hold)?.loadBoard?.id,
        )

        // Passing an empty alternateActions list removes alternates without changing primary.
        val removed = updateDraftCell(
            graph = preserved,
            boardId = "home",
            row = 0,
            column = 0,
            label = "Eating",
            vocalization = "eating",
            imageUrl = null,
            backgroundColor = null,
            language = null,
            linkedBoardId = null,
            alternateActions = emptyList(),
        )
        val afterRemove = removed.boardsById.getValue("home").buttons.single()
        assertEquals("Eating", afterRemove.label)
        assertTrue(afterRemove.alternateActions.isEmpty())
    }

    @Test
    fun canonicalizeAndCleanupAlternateBoardLinks() {
        val button = ObfButton(id = "b1", label = "Eat").withAlternateActions(
            listOf(
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.Hold,
                    loadBoard = ObfLoadBoard(name = "Food"),
                ),
                AlternateButtonAction(
                    trigger = ButtonActionTrigger.DoubleTap,
                    vocalization = "Hungry",
                ),
            )
        )
        val home = ObfBoard(format = "open-board-0.1", id = "home", name = "Home", buttons = listOf(button))
        val food = ObfBoard(format = "open-board-0.1", id = "food", name = "Food")
        val graph = BoardSetGraph(
            boardSet = ObfBoardSet(
                id = "set-1",
                name = "Core",
                rootBoardId = "home",
                boardIds = listOf("home", "food"),
                createdAt = 1L,
                updatedAt = 1L,
            ),
            boards = listOf(home, food),
        )

        val canonical = graph.canonicalizeBoardLinks()
        val canonicalButton = canonical.boardsById.getValue("home").buttons.single()
        assertEquals("food", canonicalButton.alternateAction(ButtonActionTrigger.Hold)?.loadBoard?.id)

        val remapped = canonicalButton.remapAlternateBoardLinks(mapOf("food" to "food-copy"))
        assertEquals("food-copy", remapped.alternateAction(ButtonActionTrigger.Hold)?.loadBoard?.id)

        val cleaned = remapped.withoutAlternateLinksTo("food-copy")
        assertNull(cleaned.alternateAction(ButtonActionTrigger.Hold))
        assertEquals("Hungry", cleaned.alternateAction(ButtonActionTrigger.DoubleTap)?.vocalization)
    }
}
