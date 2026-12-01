package com.eta.autoledger.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.eta.autoledger.ui.OilIcon
import com.eta.autoledger.ui.OilIcons
import com.eta.autoledger.ui.theme.OilTheme

/** 分类图标在管理与记账两个入口共用同一套圆底、强调环和分类色。 */
@Composable
fun OilCategoryIcon(
    emoji: String,
    categoryColor: Color,
    selected: Boolean,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    isAdd: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = OilTheme.colors
    val shape = CircleShape
    val fill = when {
        isAdd -> colors.surfaceMuted
        selected -> lerp(colors.accent, colors.surfaceRaised, 0.78f)
        else -> lerp(categoryColor, colors.surfaceMuted, 0.86f)
    }
    val interactionModifier = if (onClick == null) {
        Modifier
    } else {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    }
    Box(
        modifier = modifier
            .size(size)
            .then(interactionModifier)
            .clip(shape)
            .background(fill)
            .then(
                if (selected) {
                    Modifier.border(1.5.dp, colors.accent, shape)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (isAdd) {
            OilIcon(
                imageVector = OilIcons.Add,
                contentDescription = contentDescription,
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
        } else {
            OilText(
                text = emoji,
                style = OilTheme.typography.sectionTitle,
                color = colors.ink,
            )
        }
    }
}
