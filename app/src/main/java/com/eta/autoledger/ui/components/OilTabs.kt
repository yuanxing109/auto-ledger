package com.eta.autoledger.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.eta.autoledger.ui.theme.OilDimens
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.rememberMotionDuration

@Composable
fun OilTabBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OilTheme.colors
    val spacing = 4.dp
    val motion = rememberMotionDuration(180)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(56.dp)
            .clip(RoundedCornerShape(50))
            .background(colors.surfaceMuted)
            .padding(4.dp)
            .selectableGroup(),
    ) {
        if (labels.isNotEmpty()) {
            val segmentWidth = (maxWidth - spacing * (labels.size - 1)) / labels.size
            val indicatorOffset by animateDpAsState(
                targetValue = (segmentWidth + spacing) * selectedIndex,
                animationSpec = tween(motion),
                label = "oil-tab-indicator-offset",
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(colors.accent),
            )
            Row(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                labels.forEachIndexed { index, label ->
                    val selected = selectedIndex == index
                    val foreground by animateColorAsState(
                        targetValue = if (selected) colors.onAccent else colors.inkMuted,
                        animationSpec = tween(motion),
                        label = "oil-tab-foreground",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(50))
                            .selectable(
                                selected = selected,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = androidx.compose.foundation.LocalIndication.current,
                                role = Role.Tab,
                                onClick = { onSelected(index) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        OilText(
                            text = label,
                            style = OilTheme.typography.bodyStrong,
                            color = foreground,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
