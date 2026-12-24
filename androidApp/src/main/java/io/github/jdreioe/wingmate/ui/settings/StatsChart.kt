package io.github.jdreioe.wingmate.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.domain.MessageStatsDay
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.pow

internal enum class StatsChartForm { StackedColumns, Line }

/** [value] is null on days without a measurement, which leaves a gap instead of drawing zero. */
internal class StatsSeries(val label: String, val color: Color, val value: (MessageStatsDay) -> Double?)

internal class StatsColors(val spoken: Color, val deleted: Color)

/** A colour-blind-safe pair, stepped separately for light and dark cards. */
@Composable
internal fun statsColors(): StatsColors =
    if (MaterialTheme.colorScheme.surfaceContainer.luminance() < 0.5f) {
        StatsColors(spoken = Color(0xFF338CED), deleted = Color(0xFFE76624))
    } else {
        StatsColors(spoken = Color(0xFF257DE0), deleted = Color(0xFFF47230))
    }

/** One value per day. Tapping or dragging picks the day whose numbers are written above the plot. */
@Composable
internal fun StatsChart(
    days: List<MessageStatsDay>,
    series: List<StatsSeries>,
    form: StatsChartForm,
    format: @Composable (Double) -> String,
) {
    val lastMeasured = days.indexOfLast { day -> series.any { (it.value(day) ?: 0.0) > 0 } }
    if (lastMeasured < 0) return
    var selected by remember(days) { mutableIntStateOf(lastMeasured) }
    // epochDay is already a local calendar day, so it is written out without shifting it again.
    val dateFormat = remember {
        DateFormat.getDateInstance(DateFormat.MEDIUM).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }
    fun date(day: MessageStatsDay): String = dateFormat.format(Date(day.epochDay * 86_400_000))

    val largest = days.maxOf { day -> if (form == StatsChartForm.Line) series.maxOf { it.value(day) ?: 0.0 } else series.sumOf { it.value(day) ?: 0.0 } }
    val top = niceCeiling(largest)
    val description = days
        .filter { day -> series.any { (it.value(day) ?: 0.0) > 0 } }
        .map { day -> date(day) + ": " + series.map { "${it.label} ${it.value(day)?.let { value -> format(value) }.orEmpty()}" }.joinToString() }
        .joinToString("; ")

    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Row(
            Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val textStyle = MaterialTheme.typography.bodySmall
            Text(date(days[selected]), style = textStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            series.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (series.size > 1) {
                        Box(Modifier.size(8.dp).background(item.color, CircleShape))
                        Spacer(Modifier.width(6.dp))
                    }
                    val value = item.value(days[selected])?.let { format(it) } ?: stringResource(R.string.stats_no_value)
                    Text(if (series.size > 1) "${item.label} $value" else value, style = textStyle)
                }
            }
        }
        val grid = MaterialTheme.colorScheme.outlineVariant
        val surface = MaterialTheme.colorScheme.surfaceContainer
        val highlight = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
        Text(format(top), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(140.dp)
                .semantics { contentDescription = description }
                .pointerInput(days) {
                    detectTapGestures { selected = dayAt(it.x, size.width, days.size) }
                }
                .pointerInput(days) {
                    detectHorizontalDragGestures { change, _ -> selected = dayAt(change.position.x, size.width, days.size) }
                }
        ) {
            val slot = size.width / days.size
            drawRect(highlight, Offset(slot * selected, 0f), Size(slot, size.height))
            listOf(0f, size.height / 2, size.height).forEach { y ->
                drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            when (form) {
                StatsChartForm.StackedColumns -> days.forEachIndexed { index, day ->
                    drawColumn(series.map { it.color to (it.value(day) ?: 0.0) }, slot * index, slot, top)
                }
                StatsChartForm.Line -> series.forEach { item -> drawSeriesLine(days.map(item.value), item.color, surface, slot, top) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(days.first(), days.last()).forEach {
                Text(date(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun dayAt(x: Float, width: Int, count: Int) = (x / width * count).toInt().coerceIn(0, count - 1)

private fun DrawScope.drawColumn(parts: List<Pair<Color, Double>>, left: Float, slot: Float, top: Double) {
    val gap = minOf(2.dp.toPx(), slot * 0.3f)
    val width = minOf(24.dp.toPx(), slot - gap)
    val x = left + (slot - width) / 2
    val visible = parts.filter { it.second > 0 }
    var bottom = size.height
    visible.forEachIndexed { index, (color, value) ->
        val height = (value / top * size.height).toFloat()
        val isTop = index == visible.lastIndex
        val inset = if (isTop) 0f else minOf(2.dp.toPx(), height / 2)
        val radius = if (isTop) CornerRadius(minOf(4.dp.toPx(), width / 2, height)) else CornerRadius.Zero
        val path = Path().apply {
            addRoundRect(
                RoundRect(Rect(x, bottom - height + inset, x + width, bottom), topLeft = radius, topRight = radius)
            )
        }
        drawPath(path, color)
        bottom -= height
    }
}

/** Joins measurements across days without one, so the trend stays readable; only real days get a dot. */
private fun DrawScope.drawSeriesLine(values: List<Double?>, color: Color, surface: Color, slot: Float, top: Double) {
    val points = values.mapIndexedNotNull { index, value ->
        value?.let { Offset(slot * (index + 0.5f), (size.height * (1 - it / top)).toFloat()) }
    }
    points.zipWithNext { from, to -> drawLine(color, from, to, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round) }
    points.forEach {
        drawCircle(surface, radius = 6.dp.toPx(), center = it)
        drawCircle(color, radius = 4.dp.toPx(), center = it)
    }
}

/** A round axis top just above [value], at least 2 so the middle line of a count is whole. */
internal fun niceCeiling(value: Double): Double {
    if (value <= 2) return 2.0
    val magnitude = 10.0.pow(ceil(log10(value)) - 1)
    return listOf(1.0, 2.0, 4.0, 6.0, 8.0, 10.0).map { it * magnitude }.first { it >= value - 1e-9 }
}
