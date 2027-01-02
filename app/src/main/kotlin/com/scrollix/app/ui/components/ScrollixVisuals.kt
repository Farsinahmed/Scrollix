package com.scrollix.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.scrollix.app.R
import com.scrollix.app.ui.theme.ScrollixColors
import com.scrollix.core.model.AppCatalog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScrollixBrandTopBar(
    title: String,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = ScrollixColors.CrispBackground,
            titleContentColor = ScrollixColors.InkDark,
        ),
        actions = actions,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(id = R.drawable.scrollix_brand_logo),
                    contentDescription = "Scrollix logo",
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Fit,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = ScrollixColors.InkDark,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = ScrollixColors.EmeraldPrimary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        },
    )
}

@Composable
fun ScrollixSplashView() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.White, ScrollixColors.MintSurface),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(32.dp),
        ) {
            Image(
                painter = painterResource(id = R.drawable.scrollix_brand_logo),
                contentDescription = "Scrollix brand logo",
                modifier = Modifier.size(132.dp),
                contentScale = ContentScale.Fit,
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Scrollix",
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold,
                color = ScrollixColors.InkDark,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Mindful Screen Limits & Healthy Focus",
                style = MaterialTheme.typography.bodyMedium,
                color = ScrollixColors.EmeraldPrimary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * Crisp vector app icons matching the supported platforms.
 */
@Composable
fun AppBrandIcon(
    packageName: String,
    size: Dp = 44.dp,
    greyscale: Boolean = false,
) {
    val filter = if (greyscale) {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    } else {
        null
    }
    when (packageName) {
        AppCatalog.INSTAGRAM_PACKAGE -> InstagramVectorBadge(size, filter)
        AppCatalog.YOUTUBE_PACKAGE -> YouTubeVectorBadge(size, filter)
        AppCatalog.FACEBOOK_PACKAGE -> FacebookVectorBadge(size, filter)
        AppCatalog.SNAPCHAT_PACKAGE -> SnapchatVectorBadge(size, filter)
        else -> InstalledAppIconOrFallback(packageName, size, filter)
    }
}

@Composable
private fun InstalledAppIconOrFallback(
    packageName: String,
    size: Dp,
    colorFilter: ColorFilter? = null,
) {
    val context = LocalContext.current
    val bitmap: ImageBitmap? = remember(packageName) {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawable.toBitmap(width = 96, height = 96).asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            colorFilter = colorFilter,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop,
        )
    } else {
        FocusShieldSticker(size)
    }
}

@Composable
private fun InstagramVectorBadge(size: Dp, colorFilter: ColorFilter? = null) {
    val gray = colorFilter != null
    Canvas(modifier = Modifier.size(size)) {
        val r = this.size.minDimension * 0.28f
        if (gray) {
            drawRoundRect(color = Color(0xFF6B7280), cornerRadius = CornerRadius(r, r))
        } else {
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFF58529), Color(0xFFDD2A7B), Color(0xFF8134AF), Color(0xFF515BD4)),
                    start = Offset(0f, this.size.height),
                    end = Offset(this.size.width, 0f),
                ),
                cornerRadius = CornerRadius(r, r),
            )
        }
        val stroke = this.size.minDimension * 0.085f
        val pad = this.size.minDimension * 0.21f
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(pad, pad),
            size = Size(this.size.width - pad * 2f, this.size.height - pad * 2f),
            cornerRadius = CornerRadius(r * 0.72f, r * 0.72f),
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = Color.White,
            radius = this.size.minDimension * 0.145f,
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = Color.White,
            radius = this.size.minDimension * 0.045f,
            center = Offset(this.size.width * 0.67f, this.size.height * 0.33f),
        )
    }
}

@Composable
private fun YouTubeVectorBadge(size: Dp, colorFilter: ColorFilter? = null) {
    Canvas(modifier = Modifier.size(size)) {
        val r = this.size.minDimension * 0.28f
        drawRoundRect(
            color = if (colorFilter != null) Color(0xFF6B7280) else Color(0xFFFF0000),
            cornerRadius = CornerRadius(r, r),
        )
        val w = this.size.width
        val h = this.size.height
        val play = Path().apply {
            moveTo(w * 0.40f, h * 0.30f)
            lineTo(w * 0.72f, h * 0.50f)
            lineTo(w * 0.40f, h * 0.70f)
            close()
        }
        drawPath(play, color = Color.White)
    }
}

@Composable
private fun FacebookVectorBadge(size: Dp, colorFilter: ColorFilter? = null) {
    Canvas(modifier = Modifier.size(size)) {
        val r = this.size.minDimension * 0.28f
        drawRoundRect(
            color = if (colorFilter != null) Color(0xFF6B7280) else Color(0xFF1877F2),
            cornerRadius = CornerRadius(r, r),
        )
        val w = this.size.width
        val h = this.size.height
        val stroke = w * 0.13f
        // Stylized white 'f'
        val path = Path().apply {
            moveTo(w * 0.54f, h * 0.88f)
            lineTo(w * 0.54f, h * 0.37f)
            quadraticTo(w * 0.54f, h * 0.24f, w * 0.67f, h * 0.24f)
            lineTo(w * 0.74f, h * 0.24f)
        }
        drawPath(path, color = Color.White, style = Stroke(width = stroke, cap = StrokeCap.Round))
        drawLine(
            color = Color.White,
            start = Offset(w * 0.40f, h * 0.50f),
            end = Offset(w * 0.68f, h * 0.50f),
            strokeWidth = stroke * 0.9f,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun SnapchatVectorBadge(size: Dp, colorFilter: ColorFilter? = null) {
    Canvas(modifier = Modifier.size(size)) {
        val r = this.size.minDimension * 0.28f
        drawRoundRect(
            color = if (colorFilter != null) Color(0xFF9CA3AF) else Color(0xFFFFFC00),
            cornerRadius = CornerRadius(r, r),
        )
        val w = this.size.width
        val h = this.size.height
        val ghost = Path().apply {
            moveTo(w * 0.50f, h * 0.22f)
            cubicTo(w * 0.34f, h * 0.22f, w * 0.31f, h * 0.37f, w * 0.33f, h * 0.52f)
            lineTo(w * 0.23f, h * 0.68f)
            quadraticTo(w * 0.34f, h * 0.74f, w * 0.40f, h * 0.79f)
            quadraticTo(w * 0.50f, h * 0.74f, w * 0.60f, h * 0.79f)
            quadraticTo(w * 0.66f, h * 0.74f, w * 0.77f, h * 0.68f)
            lineTo(w * 0.67f, h * 0.52f)
            cubicTo(w * 0.69f, h * 0.37f, w * 0.66f, h * 0.22f, w * 0.50f, h * 0.22f)
            close()
        }
        drawPath(ghost, color = Color.White)
        drawPath(ghost, color = Color(0xFF1F2937), style = Stroke(width = w * 0.055f))
    }
}

@Composable
fun CircularLimitRing(
    progress: Float,
    centerText: String,
    modifier: Modifier = Modifier,
    size: Dp = 54.dp,
    isAlert: Boolean = false,
) {
    val activeColor = if (isAlert) ScrollixColors.AlertRed else ScrollixColors.EmeraldPrimary
    val trackColor = if (isAlert) ScrollixColors.AlertSoft else ScrollixColors.MintSoft
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 5.5.dp.toPx()
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(activeColor, ScrollixColors.MintAccent, activeColor),
                ),
                startAngle = -90f,
                sweepAngle = 360f * progress.coerceIn(0f, 1f),
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Text(
            text = centerText,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = activeColor,
        )
    }
}

/**
 * Playful clock with tiny mint leaves illustration.
 */
@Composable
fun MindfulClockLeafSticker(size: Dp = 44.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        // Soft mint glow
        drawCircle(color = ScrollixColors.MintSoft, radius = w * 0.46f)
        // Clock body
        drawCircle(
            color = ScrollixColors.EmeraldPrimary,
            radius = w * 0.30f,
            center = Offset(w * 0.46f, h * 0.56f),
            style = Stroke(width = w * 0.065f),
        )
        // Hands
        drawLine(
            color = ScrollixColors.EmeraldPrimary,
            start = Offset(w * 0.46f, h * 0.56f),
            end = Offset(w * 0.46f, h * 0.39f),
            strokeWidth = w * 0.06f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = ScrollixColors.MintAccent,
            start = Offset(w * 0.46f, h * 0.56f),
            end = Offset(w * 0.58f, h * 0.56f),
            strokeWidth = w * 0.06f,
            cap = StrokeCap.Round,
        )
        // Tiny leaves on top-right
        val leaf1 = Path().apply {
            moveTo(w * 0.64f, h * 0.28f)
            quadraticTo(w * 0.72f, h * 0.12f, w * 0.88f, h * 0.18f)
            quadraticTo(w * 0.82f, h * 0.32f, w * 0.64f, h * 0.28f)
            close()
        }
        val leaf2 = Path().apply {
            moveTo(w * 0.62f, h * 0.26f)
            quadraticTo(w * 0.48f, h * 0.14f, w * 0.56f, h * 0.06f)
            quadraticTo(w * 0.68f, h * 0.12f, w * 0.62f, h * 0.26f)
            close()
        }
        drawPath(leaf1, color = ScrollixColors.EmeraldPrimary)
        drawPath(leaf2, color = ScrollixColors.MintAccent)
    }
}

/**
 * Friendly sprout checkmark sticker for "Well Done" / positive progress states.
 */
@Composable
fun WellDoneSproutSticker(size: Dp = 44.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawCircle(color = ScrollixColors.MintSoft, radius = w * 0.46f)
        drawCircle(
            color = ScrollixColors.EmeraldPrimary,
            radius = w * 0.31f,
            center = Offset(w * 0.50f, h * 0.54f),
        )
        val check = Path().apply {
            moveTo(w * 0.36f, h * 0.54f)
            lineTo(w * 0.46f, h * 0.64f)
            lineTo(w * 0.65f, h * 0.43f)
        }
        drawPath(check, color = Color.White, style = Stroke(width = w * 0.075f, cap = StrokeCap.Round))
        // Tiny sprout leaf at top
        val sprout = Path().apply {
            moveTo(w * 0.50f, h * 0.22f)
            quadraticTo(w * 0.64f, h * 0.06f, w * 0.72f, h * 0.16f)
            quadraticTo(w * 0.60f, h * 0.25f, w * 0.50f, h * 0.22f)
            close()
        }
        drawPath(sprout, color = ScrollixColors.MintAccent)
    }
}

/**
 * Gentle cup-and-leaf sticker for Break Time & relaxed pauses.
 */
@Composable
fun BreakTimeCupSticker(size: Dp = 42.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawCircle(color = ScrollixColors.MintSoft, radius = w * 0.46f)
        // Cup body
        drawRoundRect(
            color = ScrollixColors.EmeraldPrimary,
            topLeft = Offset(w * 0.26f, h * 0.44f),
            size = Size(w * 0.42f, h * 0.32f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
        )
        // Handle
        drawCircle(
            color = ScrollixColors.EmeraldPrimary,
            radius = w * 0.10f,
            center = Offset(w * 0.70f, h * 0.58f),
            style = Stroke(width = w * 0.055f),
        )
        // Steam leaf
        val leaf = Path().apply {
            moveTo(w * 0.47f, h * 0.38f)
            quadraticTo(w * 0.36f, h * 0.22f, w * 0.52f, h * 0.16f)
            quadraticTo(w * 0.58f, h * 0.28f, w * 0.47f, h * 0.38f)
            close()
        }
        drawPath(leaf, color = ScrollixColors.MintAccent)
    }
}

@Composable
fun FocusShieldSticker(size: Dp = 44.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawCircle(color = ScrollixColors.MintSoft, radius = w * 0.46f)
        drawCircle(
            color = ScrollixColors.EmeraldPrimary,
            radius = w * 0.34f,
            style = Stroke(width = w * 0.07f, cap = StrokeCap.Round),
        )
        drawRoundRect(
            color = ScrollixColors.EmeraldPrimary,
            topLeft = Offset(w * 0.34f, h * 0.48f),
            size = Size(w * 0.32f, h * 0.24f),
            cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
        )
        drawArc(
            color = ScrollixColors.EmeraldPrimary,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.39f, h * 0.31f),
            size = Size(w * 0.22f, h * 0.26f),
            style = Stroke(width = w * 0.06f, cap = StrokeCap.Round),
        )
    }
}
