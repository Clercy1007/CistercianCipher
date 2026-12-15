package com.example.cistercian

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle as DateTextStyle
import java.util.Locale

/** Month grid. Days that hold entries are filled in (with a small count when there are several). */
@Composable
fun MonthCalendar(
    month: YearMonth,
    selected: LocalDate,
    today: LocalDate,
    counts: Map<Int, Int>,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSelect: (LocalDate) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onPrev) { Text("<") }
            Text(
                month.month.getDisplayName(DateTextStyle.FULL, Locale.getDefault()) + " " + month.year,
                fontWeight = FontWeight.Bold
            )
            TextButton(onClick = onNext) { Text(">") }
        }
        Row(Modifier.fillMaxWidth()) {
            for (d in listOf("S", "M", "T", "W", "T", "F", "S")) {
                Text(d, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp)
            }
        }
        val offset = month.atDay(1).dayOfWeek.value % 7
        val days = month.lengthOfMonth()
        val rows = (offset + days + 6) / 7
        val primary = MaterialTheme.colorScheme.primary
        val outline = MaterialTheme.colorScheme.outline
        val filled = MaterialTheme.colorScheme.primaryContainer
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val day = r * 7 + c - offset + 1
                    if (day < 1 || day > days) {
                        Box(Modifier.weight(1f).aspectRatio(1f))
                    } else {
                        val date = month.atDay(day)
                        val n = counts[day] ?: 0
                        val border = when {
                            date == selected -> Modifier.border(2.dp, primary, CircleShape)
                            date == today -> Modifier.border(1.dp, outline, CircleShape)
                            else -> Modifier
                        }
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .padding(2.dp)
                                .then(if (n > 0) Modifier.shadow(3.dp, CircleShape) else Modifier)
                                .clip(CircleShape)
                                .background(
                                    if (n > 0) Brush.verticalGradient(listOf(filled.tint(0.3f), filled.shade(0.12f)))
                                    else Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                                )
                                .then(border)
                                .clickable { onSelect(date) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(day.toString(), fontWeight = if (n > 0) FontWeight.Bold else FontWeight.Normal)
                            if (n > 1) {
                                Text(
                                    n.toString(),
                                    fontSize = 9.sp,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp, top = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
