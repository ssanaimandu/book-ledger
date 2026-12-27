package com.bookledger.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookledger.domain.model.CategoryShare
import com.bookledger.domain.model.CategoryShareMode
import com.bookledger.domain.model.PeriodChartEntry
import com.bookledger.domain.model.StatsPeriod
import com.bookledger.ui.components.ExpressiveSurfaceCard
import com.bookledger.ui.components.ReadingStreakEmblem
import com.bookledger.ui.theme.withTabularNumbers
import java.util.Locale

@Composable
fun StatsScreen(
    viewModel: StatsViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    val currentType = when (state.period) {
        is StatsPeriod.Weekly -> StatsViewModel.PeriodType.WEEKLY
        is StatsPeriod.Monthly -> StatsViewModel.PeriodType.MONTHLY
        is StatsPeriod.Yearly -> StatsViewModel.PeriodType.YEARLY
    }

    val periodTitle = when (val p = state.period) {
        is StatsPeriod.Weekly -> "${p.startDate} ~ ${p.endDate}"
        is StatsPeriod.Monthly -> "${p.yearMonth.year}년 ${p.yearMonth.monthValue}월"
        is StatsPeriod.Yearly -> "${p.year}년"
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            val types = listOf(
                StatsViewModel.PeriodType.WEEKLY to "주간",
                StatsViewModel.PeriodType.MONTHLY to "월간",
                StatsViewModel.PeriodType.YEARLY to "연간"
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                types.forEachIndexed { index, (type, label) ->
                    SegmentedButton(
                        selected = currentType == type,
                        onClick = { viewModel.selectPeriodType(type) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = types.size)
                    ) {
                        Text(label)
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = viewModel::previousPeriod) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "이전 기간")
                }
                Text(
                    text = periodTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(
                    onClick = viewModel::nextPeriod,
                    enabled = state.canGoNext
                ) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "다음 기간")
                }
            }
        }

        state.snapshot?.let { snapshot ->
            val summary = snapshot.summary
            item {
                ExpressiveSurfaceCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ReadingStreakEmblem(isActive = summary.streakDays > 0)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = if (summary.streakDays > 0) {
                                    "${summary.streakDays}일 연속 독서 중!"
                                } else {
                                    "오늘 첫 페이지를 열어보세요"
                                },
                                style = MaterialTheme.typography.titleMedium.withTabularNumbers(),
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "$periodTitle · 총 ${summary.totalPages}p 읽고 ${summary.completedCount}권 완독",
                                style = MaterialTheme.typography.bodySmall.withTabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricCard(
                        label = "읽은 페이지",
                        value = "${summary.totalPages}p",
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricCard(
                        label = "완독 권수",
                        value = "${summary.completedCount}권",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricCard(
                        label = "일평균 (경과일)",
                        value = String.format(Locale.getDefault(), "%.1fp", summary.avgPagesPerElapsedDay),
                        subValue = "활동일 ${String.format(Locale.getDefault(), "%.1fp", summary.avgPagesPerActiveDay)}",
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricCard(
                        label = "연속 독서일",
                        value = "${summary.streakDays}일",
                        subValue = "활동 ${summary.activeDays}일 / 경과 ${summary.elapsedDays}일",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (state.period is StatsPeriod.Yearly) "월별 독서량" else "일별 독서량",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        PeriodBarChart(
                            entries = snapshot.entries,
                            barColor = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "분야별 비중",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            val modes = listOf(
                                CategoryShareMode.BY_PAGES to "페이지",
                                CategoryShareMode.BY_BOOKS to "권수"
                            )
                            SingleChoiceSegmentedButtonRow {
                                modes.forEachIndexed { index, (mode, label) ->
                                    SegmentedButton(
                                        selected = state.categoryMode == mode,
                                        onClick = { viewModel.selectCategoryMode(mode) },
                                        shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size)
                                    ) {
                                        Text(label)
                                    }
                                }
                            }
                        }

                        if (snapshot.categoryShares.isEmpty()) {
                            Text(
                                text = "해당 기간의 집계 데이터가 없습니다.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            CategoryShareSection(
                                shares = snapshot.categoryShares,
                                unit = if (state.categoryMode == CategoryShareMode.BY_PAGES) "p" else "권"
                            )
                        }
                    }
                }
            }

            if (state.period is StatsPeriod.Monthly) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "AI 월간 독서 결산",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (state.monthlyReport != null) {
                                    TextButton(
                                        onClick = { viewModel.generateMonthlyReport(forceRefresh = true) },
                                        enabled = !state.isGeneratingReport
                                    ) { Text("새로 생성") }
                                }
                            }
                            Text(
                                text = "버튼을 눌렀을 때만 홈서버로 요약 데이터를 보내 결산을 생성합니다. 동일한 통계는 서버 캐시로 재사용해 LLM 호출을 최소화합니다.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val report = state.monthlyReport
                            if (report == null) {
                                Button(
                                    onClick = { viewModel.generateMonthlyReport(forceRefresh = false) },
                                    enabled = !state.isGeneratingReport
                                ) {
                                    if (state.isGeneratingReport) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("결산 생성 중...")
                                    } else {
                                        Text("AI 결산 생성")
                                    }
                                }
                            } else {
                                Text(report.summary, style = MaterialTheme.typography.bodyMedium)
                                if (report.highlights.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        report.highlights.forEach { hl ->
                                            Text("• $hl", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                                if (report.recommendations.isNotEmpty()) {
                                    Text("다음 책 추천", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        report.recommendations.forEach { rec ->
                                            Text(
                                                text = "📖 ${rec.title} (${rec.author}) — ${rec.reason}",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${if (report.cached) "캐시됨" else "새로 생성됨"} · ${report.modelUsed}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            state.reportError?.let { err ->
                                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryMetricCard(
    label: String,
    value: String,
    subValue: String? = null,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (subValue != null) {
                Text(subValue, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PeriodBarChart(
    entries: List<PeriodChartEntry>,
    barColor: Color,
    trackColor: Color
) {
    val maxPages = (entries.maxOfOrNull { it.pages } ?: 0).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
        ) {
            val count = entries.size.coerceAtLeast(1)
            val gap = if (count > 15) 2.dp.toPx() else 6.dp.toPx()
            val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)

            entries.forEachIndexed { index, entry ->
                val x = index * (barWidth + gap)
                // Zero-fill baseline track
                drawRoundRect(
                    color = trackColor.copy(alpha = 0.5f),
                    topLeft = Offset(x, size.height - 4.dp.toPx()),
                    size = Size(barWidth, 4.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx())
                )
                if (entry.pages > 0) {
                    val ratio = entry.pages.toFloat() / maxPages.toFloat()
                    val barHeight = (size.height * ratio).coerceAtLeast(4.dp.toPx())
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, size.height - barHeight),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(4.dp.toPx())
                    )
                }
            }
        }

        val labelStep = when {
            entries.size > 20 -> 5
            entries.size > 10 -> 2
            else -> 1
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            entries.forEachIndexed { index, entry ->
                if (index % labelStep == 0 || index == entries.lastIndex) {
                    Text(
                        text = entry.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryShareSection(
    shares: List<CategoryShare>,
    unit: String
) {
    val palette = listOf(
        Color(0xFF4F46E5),
        Color(0xFF0891B2),
        Color(0xFF059669),
        Color(0xFFD97706),
        Color(0xFFDC2626),
        Color(0xFF6B7280)
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Canvas(modifier = Modifier.size(116.dp)) {
            val stroke = 20.dp.toPx()
            var startAngle = -90f
            shares.forEachIndexed { index, share ->
                val sweep = (share.ratio * 360f).coerceAtLeast(1f)
                drawArc(
                    color = palette[index % palette.size],
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(width = stroke)
                )
                startAngle += sweep
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            shares.forEachIndexed { index, share ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(palette[index % palette.size])
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(share.category, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        text = "${share.value}$unit (${(share.ratio * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
