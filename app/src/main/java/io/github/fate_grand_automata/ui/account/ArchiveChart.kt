package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.archive.fruitRecovery
import io.github.fate_grand_automata.util.grouped

internal fun mark(value: Long?) = when {
    value == null -> "—"
    value > 0 -> "▲ " + value.grouped()
    value < 0 -> "▼ " + (-value).grouped()
    else -> "±0"
}

@Composable internal fun ArchiveDelta(value: Long?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Text(
        mark(value),
        modifier,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(
            minFontSize = 8.sp,
            maxFontSize = MaterialTheme.typography.labelMedium.fontSize,
        ),
        style = MaterialTheme.typography.labelMedium,
        textAlign = TextAlign.End,
        color = when {
            value == null || value == 0L -> colors.onSurfaceVariant
            value < 0 -> colors.error
            colors.surface.luminance() < .5f -> Color(0xff8ce5ac)
            else -> Color(0xff136234)
        },
    )
}

private val seriesSymbols = listOf("●", "◆", "■")

internal fun symbol(index: Int) = seriesSymbols[index % seriesSymbols.size]

@Composable internal fun seriesColor(index: Int) = when (index) {
    0 -> MaterialTheme.colorScheme.primary

    1 -> MaterialTheme.colorScheme.tertiary

    2 -> if (MaterialTheme.colorScheme.surface.luminance() < .5f) Color(0xff76d6c9) else Color(0xff00695c)

    else -> Color.hsl(
        hue = (334f + (index - 3) * 137.508f) % 360f,
        saturation = .67f,
        lightness = if (MaterialTheme.colorScheme.surface.luminance() < .5f) .73f else .37f,
    )
}

@Composable internal fun ArchiveChart(
    data: ArchiveWindow,
    names: GameNameMap,
    keys: List<String>,
    interval: Interval,
    changes: Boolean,
    chartHeight: Dp,
    showBondLedger: Boolean,
    onRemove: ((String) -> Unit)?,
    onDaily: () -> Unit,
    onChanges: (Boolean) -> Unit,
) {
    val metric = keys.first()
    val multi = keys.size > 1
    val comparing = onRemove != null
    val bond = isBondMetric(metric)
    val rank = metric == "rankSum" || metric.startsWith("r:")
    val slots = remember(data, interval) { data.slots(interval) }
    val lines = remember(data, keys, interval, changes) { keys.map { data.series(it, interval, changes) } }
    var day by rememberSaveable(keys, data.from, data.to) { mutableStateOf(data.to) }
    val index = slots.indexOfFirst { it.last >= day }.takeIf { it >= 0 } ?: slots.lastIndex
    val slot = slots[index]
    val balance = when {
        multi -> R.string.archive_value
        rank -> R.string.dashboard_total
        metric == "level" -> R.string.archive_level
        metric == "recovery" -> R.string.archive_gain
        bond || metric == "exp" || metric == "questClears" || metric == "quartzSpent" -> R.string.archive_cumulative
        else -> R.string.archive_balance
    }
    val unit = when {
        metric == "ap" || metric == "recovery" -> " AP"
        bond && !rank -> " pt"
        else -> ""
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                if (comparing) stringResource(R.string.archive_trend) else archiveLabel(metric, names),
                Modifier.weight(1f, false),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleSmall,
            )
            if (!comparing && !showBondLedger) {
                ArchiveDelta(data.delta(metric))
            }
        }
        Row(Modifier.width(116.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ArchiveButton(stringResource(balance), !changes, "balance") { onChanges(false) }
            ArchiveButton(stringResource(R.string.archive_changes), changes, "changes") { onChanges(true) }
        }
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            { day = slots[index - 1].last },
            Modifier.testTag("archive-previous").size(36.dp),
            enabled =
            index > 0,
        ) {
            Icon(Icons.AutoMirrored.Default.KeyboardArrowLeft, stringResource(R.string.archive_previous))
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            val date = if (slot.first ==
                slot.last
            ) {
                data.label(slot.last)
            } else {
                data.label(slot.first) + " – " + data.label(slot.last)
            }
            val value = lines.first()[index]
            val loss = MaterialTheme.colorScheme.error
            val amount = when {
                value == null -> "—"
                changes -> mark(value)
                else -> value.grouped()
            }
            val reading = when {
                value == null -> amount
                metric == "questClears" -> stringResource(R.string.dashboard_quest_clears, amount)
                else -> amount + unit
            }
            val text = buildAnnotatedString {
                append(date)
                if (!comparing) {
                    append("    ")
                    if (changes && value != null && value < 0) {
                        withStyle(SpanStyle(color = loss)) { append(reading) }
                    } else {
                        append(reading)
                    }
                }
            }
            Text(text, Modifier.testTag("archive-reading"), style = MaterialTheme.typography.titleSmall)
        }
        IconButton({
            day = slots[index + 1].last
        }, Modifier.testTag("archive-next").size(36.dp), enabled = index < slots.lastIndex) {
            Icon(Icons.AutoMirrored.Default.KeyboardArrowRight, stringResource(R.string.archive_next))
        }
    }
    if (onRemove != null) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            val spacing = 6.dp
            val chipWidth = ((maxWidth + spacing) / keys.size - spacing).coerceAtLeast(146.dp).coerceAtMost(maxWidth)
            val state = rememberLazyListState()
            LaunchedEffect(keys.size) {
                if (keys.size > 1) state.scrollToItem(keys.lastIndex)
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth().testTag("archive-legend"),
                state = state,
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                itemsIndexed(keys, key = { _, key -> key }) { i, key ->
                    val name = archiveLabel(key, names)
                    val value = lines[i][index]
                    Row(
                        Modifier.width(
                            chipWidth,
                        ).background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.small)
                            .testTag("archive-picked-$key")
                            .clickable(onClickLabel = stringResource(R.string.archive_remove_metric, name)) {
                                onRemove(key)
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                symbol(i) + " " + name,
                                color = seriesColor(i),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (changes) mark(value) else value.formatted(),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                autoSize = TextAutoSize.StepBased(
                                    minFontSize = 8.sp,
                                    maxFontSize = MaterialTheme.typography.bodySmall.fontSize,
                                ),
                                color = if (changes && value != null && value < 0) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                        Icon(Icons.Default.Close, null, Modifier.size(14.dp))
                    }
                }
            }
        }
    }
    Plot(data, slots, lines, index, changes, chartHeight) { day = slots[it].last }
    val count = remember(keys, data) { (data.from..data.to).count { d -> keys.all { data.value(d, it) != null } } }
    val total = data.to - data.from + 1
    val extra = when {
        changes -> stringResource(R.string.archive_before)
        multi -> null
        metric == "recovery" -> stringResource(R.string.archive_rule)
        bond && metric.startsWith("s") -> rankLine(data, metric.drop(1).toLong())
        else -> null
    }
    ArchiveCaption(
        listOfNotNull(
            stringResource(R.string.archive_coverage, count.toLong().grouped(), total.grouped()),
            if (count < total || lines.any { null in it }) stringResource(R.string.archive_gap) else null,
            extra,
        ).joinToString(" · "),
        Modifier.padding(vertical = 4.dp),
    )
    if ("quartzSpent" in keys) {
        ArchiveCaption(
            stringResource(R.string.archive_quartz_estimate, QUARTZ_PER_SUMMON),
            Modifier.padding(bottom = 4.dp).testTag("archive-quartz-estimate"),
        )
    }
    if (!changes && !multi && metric == "recovery") AppleDetails(data, slot.last, names)
    keys.forEachIndexed { i, key ->
        HorizontalDivider()
        if (multi) {
            Text(
                symbol(i) + " " + archiveLabel(key, names),
                style = MaterialTheme.typography.labelMedium,
                color = seriesColor(i),
            )
        }
        val showDailyGain = isBondMetric(key) || key == "questClears" || key == "quartzSpent"
        ArchiveStats(data, key, showDailyGain) {
            day = it
            onDaily()
            onChanges(showDailyGain)
        }
    }
}

@Composable private fun AppleDetails(data: ArchiveWindow, day: Long, names: GameNameMap) {
    val cap = data.value(day, "maxAp")
    val apples = data.value(day, "apples")
    ArchiveCaption(
        data.label(day) + " · Lv " + data.value(day, "level").formatted() + " · " +
            stringResource(R.string.archive_cap, cap.formatted(), apples.formatted()),
        Modifier.padding(top = 2.dp),
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        FRUIT_ORDER.forEach { id ->
            val count = data.value(day, id.toString())
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                ArchiveCaption(count.formatted())
                Text(archiveLabel(id.toString(), names), style = MaterialTheme.typography.labelSmall, maxLines = 2)
                Text(fruitRecovery(id, count, cap).formatted() + " AP", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable private fun ArchiveStats(data: ArchiveWindow, key: String, showDailyGain: Boolean, onDay: (Long) -> Unit) {
    val observations = remember(data, key) {
        (data.from..data.to).mapNotNull { day -> data.value(day, key)?.let { day to it } }
    }
    val low = remember(observations) { observations.minByOrNull { it.second } }
    val high = remember(observations) { observations.maxByOrNull { it.second } }
    val best = remember(data, key, showDailyGain) {
        if (showDailyGain) {
            (data.from..data.to).mapNotNull { day ->
                data.change(key, day - 1, day)?.let { day to it }
            }.maxByOrNull { it.second }
        } else {
            null
        }
    }
    val range = data.range(key)
    if (range != null && range.first < range.last && data.adjusted(range)) {
        ArchiveCaption(stringResource(R.string.archive_actual_dates, data.label(range.first), data.label(range.last)))
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Statistic(
            R.string.archive_baseline,
            data.start(key),
            range?.let { data.label(it.first) },
        )
        if (showDailyGain) {
            Statistic(
                R.string.archive_end_value,
                range?.let {
                    data.value(it.last, key)
                },
                range?.let { data.label(it.last) },
            )
            Statistic(
                R.string.archive_daily_gain,
                best?.second,
                best?.let {
                    data.label(it.first)
                },
            ) { best?.let { onDay(it.first) } }
        } else {
            Statistic(
                R.string.archive_minimum,
                low?.second,
                low?.let {
                    data.label(it.first)
                },
            ) { low?.let { onDay(it.first) } }
            Statistic(
                R.string.archive_maximum,
                high?.second,
                high?.let {
                    data.label(it.first)
                },
            ) { high?.let { onDay(it.first) } }
        }
    }
}

@Composable private fun RowScope.Statistic(label: Int, value: Long?, date: String?, onClick: (() -> Unit)? = null) {
    val active = onClick != null && date != null
    Column(
        Modifier.weight(1f).clickable(enabled = active) {
            onClick?.invoke()
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ArchiveCaption(stringResource(label))
        Text(value.formatted(), style = MaterialTheme.typography.titleSmall)
        Text(
            date.orDash(),
            style = MaterialTheme.typography.labelSmall,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun compact(value: Double): String {
    val n = kotlin.math.abs(value)
    val (scale, suffix) = when {
        n >= 1e9 -> 1e9 to "B"
        n >= 1e6 -> 1e6 to "M"
        n >= 1e3 -> 1e3 to "K"
        else -> 1.0 to ""
    }
    return String.format("%.2f", value / scale).trimEnd('0').trimEnd('.', ',') + suffix
}

@Composable private fun Plot(
    data: ArchiveWindow,
    slots: List<ArchiveSlot>,
    lines: List<List<Long?>>,
    point: Int,
    changes: Boolean,
    chartHeight: Dp,
    onSelect: (Int) -> Unit,
) {
    val selectPoint by rememberUpdatedState(onSelect)
    val colors = lines.indices.map { seriesColor(it) }
    val textStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val loss = MaterialTheme.colorScheme.error
    val measurer = rememberTextMeasurer()
    val (low, high) = remember(lines) {
        var low = Long.MAX_VALUE
        var high = Long.MIN_VALUE
        for (series in lines) {
            for (value in series) {
                if (value == null) continue
                low = minOf(low, value)
                high = maxOf(high, value)
            }
        }
        if (low > high) 0.0 to 0.0 else low.toDouble() to high.toDouble()
    }
    val min = if (changes) minOf(0.0, low) else low
    val max = maxOf(min + 1.0, if (changes) maxOf(0.0, high) else high)
    Box(Modifier.fillMaxWidth()) {
        val steps = minOf(4, (max - min).toInt().coerceAtLeast(1))
        val ticksY = (0..steps).map { i -> min + i * (max - min) / steps }
        val short = ticksY.map(::compact)
        val labels = if (short.distinct().size == short.size) short else ticksY.map { it.toLong().grouped() }
        val left = labels.maxOf { measurer.measure(it, textStyle).size.width }
        Canvas(
            Modifier.fillMaxWidth().height(chartHeight).testTag("archive-plot").pointerInput(slots, left) {
                detectTapGestures { pos ->
                    val x = (pos.x - left - 6.dp.toPx()) / (size.width - left - 22.dp.toPx()).coerceAtLeast(1f)
                    selectPoint((x * slots.size).toInt().coerceIn(slots.indices))
                }
            },
        ) {
            val origin = left + 6.dp.toPx()
            val width = (size.width - origin - 16.dp.toPx()).coerceAtLeast(1f)
            val dx = width / slots.size
            val top = 10.dp.toPx()
            val bottom = size.height - 24.dp.toPx()
            fun x(i: Int) = origin + (i + .5f) * dx
            fun y(v: Double) = bottom - ((v - min) / (max - min)).toFloat() * (bottom - top)
            labels.forEachIndexed { i, v ->
                val pos = bottom - i * (bottom - top) / steps
                val l = measurer.measure(v, textStyle)
                drawText(l, topLeft = Offset(left - l.size.width.toFloat(), pos - l.size.height / 2f))
                drawLine(grid, Offset(origin, pos), Offset(origin + width, pos), 1f)
            }
            val labelWidth = if (data.acrossYears) 90.dp else 58.dp
            val ticks = minOf(slots.size - 1, (width / labelWidth.toPx()).toInt().coerceAtLeast(1))
            for (i in 0..ticks) {
                val at = i * (slots.size - 1) / ticks.coerceAtLeast(1)
                val l = measurer.measure(data.label(slots[at].last), textStyle)
                drawText(l, topLeft = Offset(x(at) - l.size.width / 2f, bottom + 3.dp.toPx()))
            }
            drawLine(
                textStyle.color,
                Offset(x(point), top),
                Offset(x(point), bottom),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)),
            )
            lines.forEachIndexed { index, values ->
                val color = colors[index]
                val bar = minOf(dx * .8f / lines.size, 36.dp.toPx())
                var previous: Offset? = null
                val area = Path()
                val pattern = when (index % seriesSymbols.size) {
                    1 -> PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 3.dp.toPx()))
                    2 -> PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()))
                    else -> null
                }
                values.forEachIndexed { i, v ->
                    if (v == null) {
                        previous = null
                    } else {
                        val pos = Offset(x(i), y(v.toDouble()))
                        if (changes) {
                            val zero = y(0.0)
                            drawRect(
                                (if (v < 0) loss else color).copy(alpha = if (i == point) 1f else .8f),
                                Offset(pos.x + bar * (index - lines.size / 2f), minOf(zero, pos.y)),
                                Size(
                                    bar - minOf(1.dp.toPx(), .1f * bar),
                                    kotlin.math.abs(pos.y - zero).coerceAtLeast(1.dp.toPx()),
                                ),
                            )
                        } else {
                            previous?.let { p ->
                                if (lines.size == 1) {
                                    area.moveTo(p.x, bottom)
                                    area.lineTo(p.x, p.y)
                                    area.lineTo(pos.x, pos.y)
                                    area.lineTo(pos.x, bottom)
                                    area.close()
                                }
                                drawLine(color, p, pos, 2.dp.toPx(), pathEffect = pattern)
                            }
                            if (i == point || previous == null || i == values.lastIndex ||
                                values[i + 1] == null
                            ) {
                                val radius = if (i == point) 4.dp.toPx() else 2.dp.toPx()
                                when (index % seriesSymbols.size) {
                                    0 -> drawCircle(color, radius, pos)

                                    1 -> drawPath(
                                        Path().apply {
                                            moveTo(pos.x - radius, pos.y)
                                            lineTo(pos.x, pos.y - radius)
                                            lineTo(pos.x + radius, pos.y)
                                            lineTo(pos.x, pos.y + radius)
                                            close()
                                        },
                                        color,
                                    )

                                    else -> drawRect(
                                        color,
                                        Offset(pos.x - radius, pos.y - radius),
                                        Size(radius * 2, radius * 2),
                                    )
                                }
                            }
                            previous = pos
                        }
                    }
                }
                if (!area.isEmpty) {
                    drawPath(
                        area,
                        Brush.verticalGradient(listOf(color.copy(alpha = .2f), color.copy(alpha = .01f)), top, bottom),
                    )
                }
            }
        }
    }
}
