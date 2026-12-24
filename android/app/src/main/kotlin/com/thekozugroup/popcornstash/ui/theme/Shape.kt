package com.thekozugroup.popcornstash.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

object PopcornCorners {
    val control = 12.dp
    val panel = 16.dp
    val sheet = 24.dp
    val menuInset = 8.dp
    val menuItem get() = panel - menuInset
}

/**
 * Controls, panels and sheets use 12, 16 and 24dp. Compact media and tags
 * use smaller radii so thumbnails and metadata keep their shape.
 */
@Immutable
data class PopcornShapes(
    val tag: Shape = RoundedCornerShape(6.dp),
    /** The outer panel radius minus Material’s 8dp menu inset. */
    val menuItem: Shape = RoundedCornerShape(PopcornCorners.menuItem),
    val control: Shape = RoundedCornerShape(PopcornCorners.control),
    val media: Shape = RoundedCornerShape(10.dp),
    val panel: Shape = RoundedCornerShape(PopcornCorners.panel),
    val sheet: Shape = RoundedCornerShape(topStart = PopcornCorners.sheet, topEnd = PopcornCorners.sheet),
    val avatar: Shape = CircleShape,
)

val DefaultPopcornShapes = PopcornShapes()

fun popcornMaterialShapes(): Shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(PopcornCorners.control),
    medium = RoundedCornerShape(PopcornCorners.control),
    large = RoundedCornerShape(PopcornCorners.panel),
    extraLarge = RoundedCornerShape(PopcornCorners.sheet),
)
