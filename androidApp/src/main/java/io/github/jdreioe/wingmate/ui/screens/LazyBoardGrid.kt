package io.github.jdreioe.wingmate.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A read-only grid of single-cell Buttons that only composes the rows on screen. [SpanningBoardGrid]
 * composes every Button at once, which freezes and then runs out of memory on a long History.
 *
 * With [scrollEnabled] off, the first rows that fit are shown at their normal size.
 */
@Composable
internal fun LazyBoardGrid(
    items: List<BoardGridItem>,
    rowHeight: Dp,
    horizontalGap: Dp,
    verticalGap: Dp,
    pinToTop: Boolean,
    scrollEnabled: Boolean,
    focusedCell: Pair<Int, Int>?,
    modifier: Modifier = Modifier,
    content: @Composable (BoardGridItem) -> Unit,
) {
    val gridRows = remember(items) { items.groupBy { it.row }.toSortedMap().values.toList() }
    val listState = rememberLazyListState()
    LaunchedEffect(focusedCell?.first) {
        val row = focusedCell?.first ?: return@LaunchedEffect
        val layout = listState.layoutInfo
        val fullyVisible = layout.visibleItemsInfo.any {
            it.index == row && it.offset >= layout.viewportStartOffset && it.offset + it.size <= layout.viewportEndOffset
        }
        if (!fullyVisible && row in gridRows.indices) listState.scrollToItem(row)
    }
    LazyColumn(
        modifier = modifier,
        state = listState,
        userScrollEnabled = scrollEnabled,
        verticalArrangement = Arrangement.spacedBy(verticalGap, if (pinToTop) Alignment.Top else Alignment.Bottom),
    ) {
        items(gridRows) { row ->
            Row(Modifier.fillMaxWidth().height(rowHeight), horizontalArrangement = Arrangement.spacedBy(horizontalGap)) {
                row.forEach { item ->
                    val focusRing = if (item.button != null && focusedCell == item.row to item.column) {
                        Modifier
                            .testTag("board-focus-ring")
                            .border(3.dp, MaterialTheme.colorScheme.tertiary, item.button.shape?.toShape() ?: squareShape())
                    } else {
                        Modifier
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().then(focusRing)) { content(item) }
                }
            }
        }
    }
}
