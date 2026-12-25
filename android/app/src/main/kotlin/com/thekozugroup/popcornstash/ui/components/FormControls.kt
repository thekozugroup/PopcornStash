package com.thekozugroup.popcornstash.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.ui.theme.Popcorn

/** A filled editor keeps its label inside the surface at rest and while typing. */
@Composable
internal fun popcornFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Popcorn.colors.subtle,
    unfocusedContainerColor = Popcorn.colors.subtle,
    disabledContainerColor = Popcorn.colors.subtle,
    errorContainerColor = Popcorn.colors.subtle,
    focusedIndicatorColor = Popcorn.colors.focus,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    errorIndicatorColor = Popcorn.colors.error,
    focusedLabelColor = Popcorn.colors.text,
    unfocusedLabelColor = Popcorn.colors.textMuted,
    disabledLabelColor = Popcorn.colors.textMuted,
    focusedTextColor = Popcorn.colors.text,
    unfocusedTextColor = Popcorn.colors.text,
    disabledTextColor = Popcorn.colors.textMuted,
    focusedPlaceholderColor = Popcorn.colors.textMuted,
    unfocusedPlaceholderColor = Popcorn.colors.textMuted,
    focusedSupportingTextColor = Popcorn.colors.textMuted,
    unfocusedSupportingTextColor = Popcorn.colors.textMuted,
    focusedTrailingIconColor = Popcorn.colors.text,
    unfocusedTrailingIconColor = Popcorn.colors.textMuted,
    cursorColor = Popcorn.colors.text,
    errorLabelColor = Popcorn.colors.error,
    errorSupportingTextColor = Popcorn.colors.error,
    errorCursorColor = Popcorn.colors.error,
)

/** A stationary ring retains indeterminate progress semantics without running an animation. */
@Composable
internal fun BusyIndicator(color: Color, modifier: Modifier = Modifier, strokeWidth: Dp = 2.dp) {
    if (!Popcorn.reduceMotion) {
        CircularProgressIndicator(modifier, color = color, strokeWidth = strokeWidth)
    } else {
        Canvas(modifier.size(20.dp).progressSemantics()) {
            val stroke = strokeWidth.toPx()
            inset(stroke / 2) {
                drawArc(color, startAngle = -65f, sweepAngle = 280f, useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round))
            }
        }
    }
}
