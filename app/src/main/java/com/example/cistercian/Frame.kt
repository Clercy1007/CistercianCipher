package com.example.cistercian

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** A bordered frame. The page itself never scrolls; content that is too tall scrolls inside its frame. */
@Composable
fun Frame(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .border(1.5.dp, MaterialTheme.colorScheme.outline, shape)
            .clip(shape),
        content = content
    )
}
