package com.eta.autoledger.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.eta.autoledger.ui.OilIcon
import com.eta.autoledger.ui.OilIcons
import com.eta.autoledger.ui.theme.OilTheme

enum class OilStatusTone {
    Positive,
    Warning,
    Info,
    Neutral,
}

@Composable
fun OilStatusBadge(
    text: String,
    tone: OilStatusTone,
    modifier: Modifier = Modifier,
) {
    val colors = OilTheme.colors
    val toneColor: Color
    val icon = when (tone) {
        OilStatusTone.Positive -> {
            toneColor = colors.income
            OilIcons.Check
        }
        OilStatusTone.Warning -> {
            toneColor = colors.warning
            OilIcons.Warning
        }
        OilStatusTone.Info -> {
            toneColor = colors.accent
            OilIcons.Info
        }
        OilStatusTone.Neutral -> {
            toneColor = colors.inkMuted
            OilIcons.Info
        }
    }
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .background(lerp(toneColor, colors.surface, 0.84f), shape)
            .semantics { contentDescription = text }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OilIcon(
            imageVector = icon,
            contentDescription = null,
            tint = toneColor,
            modifier = Modifier.size(14.dp),
        )
        OilText(
            text = text,
            style = OilTheme.typography.label,
            color = toneColor,
            maxLines = 1,
        )
    }
}
