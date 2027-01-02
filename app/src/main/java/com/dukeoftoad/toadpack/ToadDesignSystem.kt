package com.dukeoftoad.toadpack

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal object ToadPalette {
    val Bg = Color(0xFF10100F)
    val Surface = Color(0xFF1C1B18)
    val SurfaceElevated = Color(0xFF26241F)
    val Border = Color(0xFF333029)
    val Accent = Color(0xFFFF6A2B)
    val AccentSoft = Color(0x29FF6A2B)
    val Success = Color(0xFF81C784)
    val SuccessSoft = Color(0xFF213022)
    val Danger = Color(0xFFFF8A75)
    val DangerSoft = Color(0xFF3B211D)
    val TextPrimary = Color(0xFFF2EBD9)
    val TextMuted = Color(0xFFC8C0B0)
}

internal object ToadSpace {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val cardRadius = 14.dp
    val pillRadius = 99.dp
}

@Composable
internal fun ToadCard(
    modifier: Modifier = Modifier,
    containerColor: Color = ToadPalette.Surface,
    borderColor: Color = ToadPalette.Border,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val clickableModifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier
    Card(
        modifier = clickableModifier.fillMaxWidth(),
        shape = RoundedCornerShape(ToadSpace.cardRadius),
        border = BorderStroke(1.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(ToadSpace.md),
            verticalArrangement = Arrangement.spacedBy(ToadSpace.xs),
            content = content
        )
    }
}

@Composable
internal fun ToadPillBadge(
    label: String,
    textColor: Color = ToadPalette.Accent,
    containerColor: Color = ToadPalette.AccentSoft,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(ToadSpace.pillRadius),
        color = containerColor
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
internal fun NavHomeIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(w * 0.14f, h * 0.46f)
            lineTo(w * 0.50f, h * 0.15f)
            lineTo(w * 0.86f, h * 0.46f)
            moveTo(w * 0.24f, h * 0.44f)
            lineTo(w * 0.24f, h * 0.86f)
            lineTo(w * 0.76f, h * 0.86f)
            lineTo(w * 0.76f, h * 0.44f)
        }
        drawPath(path, color = color, style = stroke)
    }
}

@Composable
internal fun NavLibraryIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.18f, h * 0.16f),
            size = Size(w * 0.64f, h * 0.68f),
            cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
            style = stroke
        )
        drawLine(color, Offset(w * 0.36f, h * 0.16f), Offset(w * 0.36f, h * 0.84f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.48f, h * 0.38f), Offset(w * 0.68f, h * 0.38f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.48f, h * 0.56f), Offset(w * 0.68f, h * 0.56f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
    }
}

@Composable
internal fun NavMapIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val pin = Path().apply {
            moveTo(w * 0.50f, h * 0.88f)
            cubicTo(w * 0.20f, h * 0.60f, w * 0.18f, h * 0.34f, w * 0.34f, h * 0.20f)
            cubicTo(w * 0.44f, h * 0.12f, w * 0.56f, h * 0.12f, w * 0.66f, h * 0.20f)
            cubicTo(w * 0.82f, h * 0.34f, w * 0.80f, h * 0.60f, w * 0.50f, h * 0.88f)
            close()
        }
        drawPath(pin, color = color, style = stroke)
        drawCircle(color = color, radius = w * 0.11f, center = Offset(w * 0.50f, h * 0.40f), style = stroke)
    }
}

@Composable
internal fun NavSearchIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round)
        drawCircle(color = color, radius = w * 0.28f, center = Offset(w * 0.43f, h * 0.43f), style = stroke)
        drawLine(color, Offset(w * 0.64f, h * 0.64f), Offset(w * 0.86f, h * 0.86f), strokeWidth = w * 0.105f, cap = StrokeCap.Round)
    }
}

@Composable
internal fun NavToolsIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(color = color, radius = w * 0.35f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
        val needle = Path().apply {
            moveTo(w * 0.50f, h * 0.24f)
            lineTo(w * 0.60f, h * 0.50f)
            lineTo(w * 0.50f, h * 0.76f)
            lineTo(w * 0.40f, h * 0.50f)
            close()
        }
        drawPath(needle, color = color, style = stroke)
    }
}
