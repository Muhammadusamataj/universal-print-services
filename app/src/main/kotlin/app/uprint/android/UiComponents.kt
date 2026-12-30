package app.uprint.android

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Soft 1dp hairline for cards, matching the AMOLED/off-white border colour. */
@Composable
fun hairlineBorder() = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/** Neutral studio backdrop colour behind floating paper previews (Apple Preview style). */
@Composable
fun paperStageColor(darkStudio: Boolean = false): Color {
    if (darkStudio) return Color(0xFF0D0D0F)
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (dark) Color(0xFF121214) else Color(0xFFEAEAEF)
}

/** Subtle spring press-in scale + haptic feedback feel for Apple-style interactive tiles. */
@Composable
fun rememberHapticTap(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) {
        { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }
}

/** Tactile clickable modifier with subtle spring scale (0.97×) and optional haptic tick. */
fun Modifier.appleClickable(
    enabled: Boolean = true,
    haptic: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "pressScale",
    )
    val haptics = LocalHapticFeedback.current
    this
        .graphicsLayer(scaleX = scale, scaleY = scale)
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
        ) {
            if (haptic) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

enum class BadgeTone { GREEN, BLUE, AMBER, NEUTRAL }

/** Pill-shaped status chip (instead of a heavy button). Colours are chosen for the current theme. */
@Composable
fun StatusBadge(text: String, tone: BadgeTone, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val background = when (tone) {
        BadgeTone.GREEN -> if (dark) Color(0xFF0E3B2E) else Color(0xFFDCFCE7)
        BadgeTone.BLUE -> if (dark) Color(0xFF0B2B4A) else Color(0xFFDBEAFE)
        BadgeTone.AMBER -> if (dark) Color(0xFF3B2A06) else Color(0xFFFEF3C7)
        BadgeTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant
    }
    val foreground = when (tone) {
        BadgeTone.GREEN -> if (dark) Color(0xFF9CF2C8) else Color(0xFF166534)
        BadgeTone.BLUE -> if (dark) Color(0xFFA9CDF7) else Color(0xFF1E40AF)
        BadgeTone.AMBER -> if (dark) Color(0xFFFFD98A) else Color(0xFF92400E)
        BadgeTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text,
        modifier.clip(RoundedCornerShape(50)).background(background).padding(horizontal = 9.dp, vertical = 2.dp),
        color = foreground,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
    )
}

/** Progress bar that eases to the new value instead of jumping. */
@Composable
fun SmoothLinearProgress(progress: Float, modifier: Modifier = Modifier) {
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), tween(300), label = "progress")
    LinearProgressIndicator(progress = { p }, modifier = modifier)
}

/** A section title with an optional trailing text action. */
@Composable
fun SectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(action) }
        }
    }
}

/** Neutral Apple Preview studio backdrop containing a floating paper sheet and overlay controls. */
@Composable
fun PaperStage(
    modifier: Modifier = Modifier,
    darkStudio: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier.background(paperStageColor(darkStudio)),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** Apple Settings / Shortcuts colored rounded-square icon badge. */
@Composable
fun SquircleIcon(
    icon: @Composable () -> Unit,
    bg: Color,
    tint: Color = Color.White,
    size: Dp = 34.dp,
) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(9.dp)).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides tint,
            content = icon,
        )
    }
}

/** iOS grouped inset card container with crisp hairline border and optional section header. */
@Composable
fun InsetGroup(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) {
            Text(
                title.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
            )
        }
        Surface(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = hairlineBorder(),
        ) {
            Column(content = content)
        }
    }
}

/** Single row inside an [InsetGroup] with squircle icon, subtitle, chevron and inset divider. */
@Composable
fun InsetRow(
    title: String,
    subtitle: String? = null,
    icon: @Composable () -> Unit,
    iconBg: Color,
    iconTint: Color = Color.White,
    showDivider: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val tap = rememberHapticTap()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { tap(); onClick() }
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SquircleIcon(icon = icon, bg = iconBg, tint = iconTint)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                trailing()
            } else {
                Icon(
                    painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.outline,
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 60.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

/** Vertical icon + label button for sleek 5-item Apple bottom docks. */
@Composable
fun DockActionItem(
    icon: @Composable () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val tap = rememberHapticTap()
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        highlighted -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) { tap(); onClick() }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides tint,
            content = icon,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Sleek floating pill notification banner (replaces raw inline status text). */
@Composable
fun FloatingPillBanner(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    Surface(
        modifier,
        shape = RoundedCornerShape(50),
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.inverseSurface,
        shadowElevation = 4.dp,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.inverseOnSurface,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Friendly empty state with an icon, a short title, a body and an optional action. */
@Composable
fun EmptyState(
    icon: Int,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null && onAction != null) FilledTonalButton(onClick = onAction) { Text(action) }
    }
}

/** Pulsing placeholder used while a list loads (instead of a bare spinner). */
@Composable
fun SkeletonBox(modifier: Modifier, shape: Shape = MaterialTheme.shapes.small) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "skeletonAlpha",
    )
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha), shape))
}

/** CamScanner-style GPU laser scan beam overlay with subtle corner viewfinder brackets. */
@Composable
fun ScanBeamOverlay(
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val transition = rememberInfiniteTransition(label = "scanBeam")
    val pos by transition.animateFloat(
        initialValue = 0.04f,
        targetValue = 0.96f,
        animationSpec = infiniteRepeatable(
            animation = tween(1350, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "scanBeamPos",
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val y = h * pos
        val trailH = (h * 0.16f).coerceAtLeast(18f)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    accentColor.copy(alpha = 0.16f),
                    accentColor.copy(alpha = 0.34f),
                ),
                startY = (y - trailH).coerceAtLeast(0f),
                endY = y,
            ),
            topLeft = Offset(0f, (y - trailH).coerceAtLeast(0f)),
            size = androidx.compose.ui.geometry.Size(w, y - (y - trailH).coerceAtLeast(0f)),
        )
        drawLine(
            color = accentColor,
            start = Offset(0f, y),
            end = Offset(w, y),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
        // Corner viewfinder brackets.
        val corner = minOf(14.dp.toPx(), minOf(w, h) * 0.24f)
        val stroke = 2.5.dp.toPx()
        val inset = 2.dp.toPx()
        val bracket = accentColor.copy(alpha = 0.85f)
        // Top-left
        drawLine(bracket, Offset(inset, inset + corner), Offset(inset, inset), stroke, StrokeCap.Round)
        drawLine(bracket, Offset(inset, inset), Offset(inset + corner, inset), stroke, StrokeCap.Round)
        // Top-right
        drawLine(bracket, Offset(w - inset - corner, inset), Offset(w - inset, inset), stroke, StrokeCap.Round)
        drawLine(bracket, Offset(w - inset, inset), Offset(w - inset, inset + corner), stroke, StrokeCap.Round)
        // Bottom-left
        drawLine(bracket, Offset(inset, h - inset - corner), Offset(inset, h - inset), stroke, StrokeCap.Round)
        drawLine(bracket, Offset(inset, h - inset), Offset(inset + corner, h - inset), stroke, StrokeCap.Round)
        // Bottom-right
        drawLine(bracket, Offset(w - inset - corner, h - inset), Offset(w - inset, h - inset), stroke, StrokeCap.Round)
        drawLine(bracket, Offset(w - inset, h - inset), Offset(w - inset, h - inset - corner), stroke, StrokeCap.Round)
    }
}

/** Mini white paper sheet with a live sweeping [ScanBeamOverlay] for import/print processing dialogs. */
@Composable
fun AnimatedScanCard(
    modifier: Modifier = Modifier.size(64.dp, 84.dp),
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = Color.White,
        border = hairlineBorder(),
        shadowElevation = 3.dp,
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 9.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.fillMaxWidth(0.55f).height(4.dp).clip(RoundedCornerShape(50)).background(Color(0xFFCBD5E1)))
                Box(Modifier.fillMaxWidth(0.92f).height(3.dp).clip(RoundedCornerShape(50)).background(Color(0xFFE2E8F0)))
                Box(Modifier.fillMaxWidth(0.84f).height(3.dp).clip(RoundedCornerShape(50)).background(Color(0xFFE2E8F0)))
                Box(Modifier.fillMaxWidth(0.76f).height(3.dp).clip(RoundedCornerShape(50)).background(Color(0xFFE2E8F0)))
                Box(Modifier.fillMaxWidth(0.88f).height(3.dp).clip(RoundedCornerShape(50)).background(Color(0xFFE2E8F0)))
                Box(Modifier.fillMaxWidth(0.50f).height(3.dp).clip(RoundedCornerShape(50)).background(Color(0xFFE2E8F0)))
            }
            ScanBeamOverlay(Modifier.fillMaxSize(), accentColor = accentColor)
        }
    }
}

/** Apple-style emerald checkmark circle with spring pop and animated stroke draw + haptic tick. */
@Composable
fun AnimatedSuccessCheckmark(modifier: Modifier = Modifier.size(44.dp)) {
    val haptics = LocalHapticFeedback.current
    val targetScale = remember { mutableFloatStateOf(0.6f) }
    val targetProgress = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        targetScale.floatValue = 1f
        targetProgress.floatValue = 1f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale.floatValue,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMediumLow),
        label = "checkScale",
    )
    val drawProgress by animateFloatAsState(
        targetValue = targetProgress.floatValue,
        animationSpec = tween(durationMillis = 340),
        label = "checkDraw",
    )
    Box(
        modifier
            .graphicsLayer(scaleX = scale, scaleY = scale)
            .clip(CircleShape)
            .background(Color(0xFF10B981)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val w = size.width
            val h = size.height
            val p1 = Offset(w * 0.14f, h * 0.52f)
            val p2 = Offset(w * 0.42f, h * 0.78f)
            val p3 = Offset(w * 0.88f, h * 0.24f)
            val path = Path().apply {
                moveTo(p1.x, p1.y)
                if (drawProgress <= 0.4f) {
                    val t = (drawProgress / 0.4f).coerceIn(0f, 1f)
                    lineTo(p1.x + (p2.x - p1.x) * t, p1.y + (p2.y - p1.y) * t)
                } else {
                    lineTo(p2.x, p2.y)
                    val t = ((drawProgress - 0.4f) / 0.6f).coerceIn(0f, 1f)
                    lineTo(p2.x + (p3.x - p2.x) * t, p2.y + (p3.y - p2.y) * t)
                }
            }
            drawPath(
                path = path,
                color = Color.White,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

/** Smoothly sliding/fading floating status pill banner. */
@Composable
fun AnimatedFloatingBanner(
    text: String?,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(180)) + slideInVertically(
            animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        ) { it / 2 },
        exit = fadeOut(tween(150)),
        modifier = modifier,
    ) {
        if (text != null) {
            FloatingPillBanner(text = text, isError = isError)
        }
    }
}
