package io.legado.app.ui.book.readRecord.components

import io.legado.app.lib.theme.eInkGrayscale

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.legado.app.R
import androidx.compose.ui.platform.LocalContext
import io.legado.app.utils.formatReadDuration
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.*

enum class HeatmapMode {
    COUNT,
    TIME,
}

/** 阅读日历统计周期：日 / 周 / 月 / 年。 */
enum class HeatmapPeriod {
    DAY,
    WEEK,
    MONTH,
    YEAR,
}

private const val HEATMAP_COUNT_BASELINE = 6
private const val HEATMAP_TIME_BASELINE_MINUTES = 120

/**
 * 周期对应的日期闭区间。周边界固定为周一 → 周日，与日历网格的排布一致。
 */
private fun HeatmapPeriod.rangeOf(anchor: LocalDate): Pair<LocalDate, LocalDate> = when (this) {
    HeatmapPeriod.DAY -> anchor to anchor
    HeatmapPeriod.WEEK -> {
        val start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        start to start.plusDays(6)
    }
    HeatmapPeriod.MONTH -> {
        val start = anchor.withDayOfMonth(1)
        start to anchor.with(TemporalAdjusters.lastDayOfMonth())
    }
    HeatmapPeriod.YEAR -> {
        val start = anchor.withDayOfYear(1)
        start to anchor.with(TemporalAdjusters.lastDayOfYear())
    }
}

/** 按周期步进锚点日期，供左右箭头翻页使用。 */
private fun HeatmapPeriod.shift(anchor: LocalDate, amount: Long): LocalDate = when (this) {
    HeatmapPeriod.DAY -> anchor.plusDays(amount)
    HeatmapPeriod.WEEK -> anchor.plusWeeks(amount)
    HeatmapPeriod.MONTH -> anchor.plusMonths(amount)
    HeatmapPeriod.YEAR -> anchor.plusYears(amount)
}

@Composable
fun HeatmapCalendarStartAction(
    currentMode: HeatmapMode,
    onModeChanged: (HeatmapMode) -> Unit,
) {
    Row {
        FilterChip(
            selected = currentMode == HeatmapMode.COUNT,
            onClick = { onModeChanged(HeatmapMode.COUNT) },
            label = { Text(stringResource(R.string.rr_heatmap_count)) },
            modifier = Modifier.padding(end = 4.dp),
        )
        FilterChip(
            selected = currentMode == HeatmapMode.TIME,
            onClick = { onModeChanged(HeatmapMode.TIME) },
            label = { Text(stringResource(R.string.rr_heatmap_duration)) },
        )
    }
}

@Composable
fun HeatmapCalendarEndAction(
    onClearDate: () -> Unit,
) {
    TextButton(onClick = onClearDate) {
        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(modifier = Modifier.width(4.dp))
        Text(stringResource(R.string.rr_heatmap_clear_filter), color = MaterialTheme.colorScheme.error)
    }
}

/**
 * 统计周期选择器（日 / 周 / 月 / 年），切换后统计卡片与日历网格一起跟随。
 */
@Composable
private fun HeatmapPeriodSelector(
    period: HeatmapPeriod,
    onPeriodChanged: (HeatmapPeriod) -> Unit,
) {
    val periods = HeatmapPeriod.entries
    val labels = listOf(
        stringResource(R.string.rr_heatmap_period_day),
        stringResource(R.string.rr_heatmap_period_week),
        stringResource(R.string.rr_heatmap_period_month),
        stringResource(R.string.rr_heatmap_period_year),
    )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        periods.forEachIndexed { index, item ->
            SegmentedButton(
                selected = period == item,
                onClick = { onPeriodChanged(item) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = periods.size),
                label = {
                    Text(
                        text = labels[index],
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                },
            )
        }
    }
}

@Composable
fun HeatmapCalendarSection(
    dailyReadCounts: Map<LocalDate, Int>,
    dailyReadTimes: Map<LocalDate, Long>,
    currentMode: HeatmapMode,
    selectedDate: LocalDate?,
    onDateSelected: (LocalDate?) -> Unit,
) {
    val context = LocalContext.current
    val today = LocalDate.now()
    // 统计周期与锚点日期：锚点决定统计区间，也决定下方日历网格显示哪个月
    var period by remember { mutableStateOf(HeatmapPeriod.MONTH) }
    var anchorDate by remember { mutableStateOf(selectedDate ?: today) }
    // 在日历里点选某天后，统计区间跟随到该天所在的日 / 周 / 月 / 年
    LaunchedEffect(selectedDate) {
        selectedDate?.let { anchorDate = it }
    }
    val yearMonth = remember(anchorDate) { YearMonth.from(anchorDate) }
    val range = remember(anchorDate, period) { period.rangeOf(anchorDate) }
    val timesStr = stringResource(R.string.rr_heatmap_times)
    val dayUnitStr = stringResource(R.string.rr_heatmap_day_unit)
    val prevMonthStr = stringResource(R.string.rr_heatmap_prev_month)
    val nextMonthStr = stringResource(R.string.rr_heatmap_next_month)
    val prevPeriodStr = stringResource(R.string.rr_heatmap_prev_period)
    val nextPeriodStr = stringResource(R.string.rr_heatmap_next_period)
    val showByCountStr = stringResource(R.string.rr_heatmap_show_by_count)
    val showByDurationStr = stringResource(R.string.rr_heatmap_show_by_duration)
    val dateFormatStr = stringResource(R.string.rr_heatmap_date_format)
    val shortDateFormatStr = stringResource(R.string.rr_heatmap_short_date_format)

    val maxValue = remember(dailyReadCounts, dailyReadTimes, currentMode) {
        if (currentMode == HeatmapMode.COUNT) {
            (dailyReadCounts.values.maxOrNull() ?: 1).coerceAtLeast(HEATMAP_COUNT_BASELINE)
        } else {
            val maxTime = dailyReadTimes.values.maxOrNull() ?: 1L
            ((maxTime / 60000).toInt()).coerceAtLeast(HEATMAP_TIME_BASELINE_MINUTES)
        }
    }

    val periodDays = remember(range) {
        generateSequence(range.first) { it.plusDays(1) }
            .takeWhile { !it.isAfter(range.second) }
            .toList()
    }
    val periodReadCount = remember(periodDays, dailyReadCounts) {
        periodDays.sumOf { dailyReadCounts[it] ?: 0 }
    }
    val periodReadTime = remember(periodDays, dailyReadTimes) {
        periodDays.sumOf { dailyReadTimes[it] ?: 0L }
    }
    val activeDays = remember(periodDays, dailyReadCounts, dailyReadTimes) {
        periodDays.count { (dailyReadCounts[it] ?: 0) > 0 || (dailyReadTimes[it] ?: 0L) > 0L }
    }

    val periodTitle = when (period) {
        HeatmapPeriod.DAY -> anchorDate.format(DateTimeFormatter.ofPattern(dateFormatStr, Locale.CHINA))
        HeatmapPeriod.WEEK -> stringResource(
            R.string.rr_heatmap_date_range,
            range.first.format(DateTimeFormatter.ofPattern(shortDateFormatStr, Locale.CHINA)),
            range.second.format(DateTimeFormatter.ofPattern(shortDateFormatStr, Locale.CHINA)),
        )
        HeatmapPeriod.MONTH -> stringResource(R.string.rr_heatmap_year_month, yearMonth.year, yearMonth.monthValue)
        HeatmapPeriod.YEAR -> stringResource(R.string.rr_heatmap_year, anchorDate.year)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HeatmapPeriodSelector(
            period = period,
            onPeriodChanged = { period = it },
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { anchorDate = period.shift(anchorDate, -1) },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = if (period == HeatmapPeriod.MONTH) prevMonthStr else prevPeriodStr,
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = periodTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (currentMode == HeatmapMode.COUNT) showByCountStr else showByDurationStr,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    IconButton(
                        onClick = { anchorDate = period.shift(anchorDate, 1) },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = if (period == HeatmapPeriod.MONTH) nextMonthStr else nextPeriodStr,
                        )
                    }
                }

                // 时长文案可能换行，用固有高度让三格等高、底边对齐
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MonthStatPill(
                        label = stringResource(R.string.rr_heatmap_read),
                        value = "$periodReadCount$timesStr",
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    MonthStatPill(
                        label = stringResource(R.string.rr_heatmap_duration),
                        value = formatReadDuration(context, periodReadTime),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    // 单日统计下「活跃天数」恒为 0/1，没有信息量，只在周/月/年展示
                    if (period != HeatmapPeriod.DAY) {
                        MonthStatPill(
                            label = stringResource(R.string.rr_heatmap_days),
                            value = "$activeDays$dayUnitStr",
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            listOf(
                stringResource(R.string.rr_heatmap_mon),
                stringResource(R.string.rr_heatmap_tue),
                stringResource(R.string.rr_heatmap_wed),
                stringResource(R.string.rr_heatmap_thu),
                stringResource(R.string.rr_heatmap_fri),
                stringResource(R.string.rr_heatmap_sat),
                stringResource(R.string.rr_heatmap_sun),
            ).forEach { day ->
                Text(
                    text = day,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )
            }
        }

        MonthCalendarGrid(
            yearMonth = yearMonth,
            dailyReadCounts = dailyReadCounts,
            dailyReadTimes = dailyReadTimes,
            mode = currentMode,
            maxValue = maxValue,
            selectedDate = selectedDate,
            focusedDate = anchorDate,
            onDateSelected = onDateSelected,
        )

        HeatmapLegend()

        if (selectedDate != null) {
            SelectedDateSummary(
                date = selectedDate,
                readCount = dailyReadCounts[selectedDate] ?: 0,
                readTime = dailyReadTimes[selectedDate] ?: 0L,
                onClearDate = { onDateSelected(null) },
            )
        }
    }
}

@Composable
fun MonthCalendarGrid(
    yearMonth: YearMonth,
    dailyReadCounts: Map<LocalDate, Int>,
    dailyReadTimes: Map<LocalDate, Long>,
    mode: HeatmapMode,
    maxValue: Int,
    selectedDate: LocalDate?,
    focusedDate: LocalDate,
    onDateSelected: (LocalDate?) -> Unit,
) {
    val firstDayOfMonth = yearMonth.atDay(1)
    val lastDayOfMonth = yearMonth.atEndOfMonth()
    val firstDayOfWeek = firstDayOfMonth.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    val days = remember(firstDayOfWeek, lastDayOfMonth) {
        generateSequence(firstDayOfWeek) { it.plusDays(1) }
            .takeWhile { !it.isAfter(lastDayOfMonth) || it.dayOfWeek != DayOfWeek.SUNDAY }
            .toList()
    }

    val weeks = days.chunked(7)

    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        weeks.forEach { week ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                week.forEach { date ->
                    val isCurrentMonth = date.month == yearMonth.month

                    val value = if (mode == HeatmapMode.COUNT) {
                        dailyReadCounts[date] ?: 0
                    } else {
                        ((dailyReadTimes[date] ?: 0L) / 60000).toInt()
                    }

                    val isSelected = date == selectedDate
                    val isFocused = date == focusedDate
                    val backgroundColor = heatmapCellColor(
                        value = value,
                        maxValue = maxValue,
                        isCurrentMonth = isCurrentMonth,
                        isSelected = isSelected,
                    )
                    val textColor = heatmapTextColor(
                        value = value,
                        maxValue = maxValue,
                        isCurrentMonth = isCurrentMonth,
                        isSelected = isSelected,
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(backgroundColor)
                            .then(
                                if (isSelected) {
                                    Modifier.border(
                                        width = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f),
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                } else if (isFocused) {
                                    Modifier.border(
                                        width = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clickable(enabled = isCurrentMonth) {
                                onDateSelected(if (isSelected) null else date)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = date.dayOfMonth.toString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor,
                            fontWeight = if (isFocused || isSelected) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun HeatmapWeekColumn(
    week: List<LocalDate>,
    dailyReadCounts: Map<LocalDate, Int>,
    dailyReadTimes: Map<LocalDate, Long>,
    mode: HeatmapMode,
    maxValue: Int,
    selectedDate: LocalDate?,
    today: LocalDate,
    onDateSelected: (LocalDate?) -> Unit,
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface

    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        week.forEach { date ->
            val value = if (mode == HeatmapMode.COUNT) {
                dailyReadCounts[date] ?: 0
            } else {
                ((dailyReadTimes[date] ?: 0L) / 60000).toInt()
            }

            val isSelected = date == selectedDate
            val isToday = date == today

            val color = when {
                isSelected -> MaterialTheme.colorScheme.primary
                value == 0 -> MaterialTheme.colorScheme.surfaceVariant
                else -> {
                    val intensity = (value.toFloat() / maxValue).coerceIn(0f, 1f)
                    Color(
                        red = onSurfaceColor.red * intensity + surfaceColor.red * (1 - intensity),
                        green = onSurfaceColor.green * intensity + surfaceColor.green * (1 - intensity),
                        blue = onSurfaceColor.blue * intensity + surfaceColor.blue * (1 - intensity),
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .size(16.dp)
                    .clickable {
                        onDateSelected(
                            if (isSelected) null else date,
                        )
                    },
                shape = RoundedCornerShape(2.dp),
                color = color,
                shadowElevation = 2.dp,
            ) {
                if (isToday && !isSelected) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(1.dp)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(2.dp),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
fun HeatmapLegend() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.rr_heatmap_less), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(4.dp))
        repeat(5) { index ->
            val color = if (index == 0) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
            } else {
                val ratio = index / 4f
                val intensity = ratio * ratio
                lerp(
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
                    MaterialTheme.colorScheme.primary,
                    intensity,
                )
            }
            Surface(
                modifier = Modifier
                    .size(14.dp)
                    .padding(1.dp),
                shape = RoundedCornerShape(3.dp),
                color = color,
            ) {}
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(stringResource(R.string.rr_heatmap_more), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MonthStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SelectedDateSummary(
    date: LocalDate,
    readCount: Int,
    readTime: Long,
    onClearDate: () -> Unit,
) {
    val context = LocalContext.current
    val timesStr = stringResource(R.string.rr_heatmap_times)
    val dateFormatStr = stringResource(R.string.rr_heatmap_date_format)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = date.format(DateTimeFormatter.ofPattern(dateFormatStr, Locale.CHINA)),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${readCount}$timesStr · ${formatReadDuration(context, readTime)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HeatmapCalendarEndAction(onClearDate = onClearDate)
        }
    }
}

@Composable
private fun heatmapCellColor(
    value: Int,
    maxValue: Int,
    isCurrentMonth: Boolean,
    isSelected: Boolean,
): Color {
    if (isSelected) {
        return MaterialTheme.colorScheme.primary
    }
    if (!isCurrentMonth) {
        return MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
    }
    if (value <= 0) {
        return MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
    }
    val ratio = (value.toFloat() / maxValue).coerceIn(0f, 1f)
    val intensity = ratio * ratio
    return lerp(
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
        MaterialTheme.colorScheme.primary,
        intensity,
    )
}

@Composable
private fun heatmapTextColor(
    value: Int,
    maxValue: Int,
    isCurrentMonth: Boolean,
    isSelected: Boolean,
): Color {
    if (isSelected) {
        return MaterialTheme.colorScheme.onPrimary
    }
    if (!isCurrentMonth) {
        return MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    }
    if (value <= 0) {
        return MaterialTheme.colorScheme.onSurfaceVariant
    }
    val ratio = (value.toFloat() / maxValue).coerceIn(0f, 1f)
    return if (ratio > 0.72f) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
}

@Composable
fun rememberDateRange(weeksToShow: Int): Pair<LocalDate, LocalDate> {
    val today = LocalDate.now()
    val startDate = today.minusWeeks(weeksToShow.toLong()).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return remember(weeksToShow) { startDate to today }
}

@Composable
fun rememberWeeks(startDate: LocalDate, weeksToShow: Int): List<List<LocalDate>> = remember(startDate, weeksToShow) {
    (0 until weeksToShow).map { weekIndex ->
        (0 until 7).map { dayIndex ->
            startDate.plusWeeks(weekIndex.toLong()).plusDays(dayIndex.toLong())
        }
    }
}

@Composable
fun rememberDaysInRange(startDate: LocalDate, endDate: LocalDate): List<LocalDate> = remember(startDate, endDate) {
    generateSequence(startDate) { it.plusDays(1) }
        .takeWhile { !it.isAfter(endDate) }
        .toList()
}

@Composable
fun NoEarlierDataIndicator(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.rr_heatmap_no_earlier_data),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeatmapCalendarBottomSheet(
    dailyReadCounts: Map<LocalDate, Int>,
    dailyReadTimes: Map<LocalDate, Long>,
    currentMode: HeatmapMode,
    selectedDate: LocalDate?,
    onDateSelected: (LocalDate?) -> Unit,
    onModeChanged: (HeatmapMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        // 只保留 Bottom 侧 insets：M3 默认的 safeDrawing(Top+Bottom) 中 Top 部分会因
        // ModalBottomSheet 内部 consumeWindowInsets(top = sheetState.offset) 随 offset 变化，
        // 导致内容顶 padding → 内容高度(fillMaxHeight) → Expanded 锚点 联动，滚动时整个弹窗抖动；
        // 去掉 Top 侧即可切断该反馈回路。
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) },
    ) {
        // 顶部用不受消耗链影响的静态状态栏高度补偿（asPaddingValues 不扣除
        // consumeWindowInsets 传入的 offset），满屏时标题不会顶到状态栏下
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        // 灰阶贴在内容根：sheet 宿主带 offset 平移，贴在 ModalBottomSheet 的 modifier 上会被图层边界裁掉下半截
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .eInkGrayscale()
                .padding(top = statusBarTop)
                .fillMaxHeight(0.88f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.rr_heatmap_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.rr_heatmap_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HeatmapCalendarStartAction(
                        currentMode = currentMode,
                        onModeChanged = onModeChanged,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            HeatmapCalendarSection(
                dailyReadCounts = dailyReadCounts,
                dailyReadTimes = dailyReadTimes,
                currentMode = currentMode,
                selectedDate = selectedDate,
                onDateSelected = { date ->
                    onDateSelected(date)
                },
            )
        }
    }
}
