package com.eta.autoledger.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import com.eta.autoledger.ui.rememberMotionDuration
import com.eta.autoledger.ui.theme.OilTheme

@Composable
fun OilProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    indeterminate: Boolean = false,
) {
    val duration = rememberMotionDuration(240)
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(duration),
        label = "oil-progress",
    )
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(shape)
            .background(OilTheme.colors.surfaceMuted),
    ) {
        if (indeterminate) {
            val transition = rememberInfiniteTransition(label = "oil-progress-indeterminate")
            val shift by transition.animateFloat(
                initialValue = -0.35f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1_100, easing = LinearEasing),
                ),
                label = "oil-progress-shift",
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                Box(
                    modifier = Modifier
                        .width(maxWidth * 0.34f)
                        .fillMaxHeight()
                        .offset { IntOffset(x = (maxWidth * shift).roundToPx(), y = 0) }
                        .background(OilTheme.colors.accent),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animated)
                    .fillMaxHeight()
                    .background(OilTheme.colors.accent),
            )
        }
    }
}
