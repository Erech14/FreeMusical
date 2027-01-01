package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.player.LibraryStartup
import com.example.ui.Strings
import com.example.ui.theme.GlassPalette
import com.example.ui.theme.LocalGlassAccessibility
import com.example.ui.theme.aurora

@Composable
internal fun LibraryLoadingScreen(
    startup: LibraryStartup,
    language: String,
    glass: GlassPalette,
    modifier: Modifier = Modifier
) {
    val accessibility = LocalGlassAccessibility.current
    val preparing = startup.total > 0
    BoxWithConstraints(
        modifier.fillMaxSize().testTag("library_startup").aurora(glass.isDark)
            .drawWithCache {
                val glow = Brush.radialGradient(
                    listOf(glass.iris.copy(.34f), glass.cyan.copy(.10f), glass.cyan.copy(0f)),
                    radius = 140.dp.toPx()
                )
                onDrawBehind {
                    if (!accessibility.reduceTransparency) drawRect(glow)
                }
            }
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        val tall = maxHeight >= 320.dp
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Сохраняем центр знака при переходе из системного окна в Compose.
            if (tall) Spacer(Modifier.height(44.dp))
            Box(Modifier.size(148.dp), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.startup_record), null, Modifier.requiredSize(288.dp))
                if (preparing) {
                    CircularProgressIndicator(
                        progress = { startup.prepared.toFloat() / startup.total },
                        modifier = Modifier.fillMaxSize(), color = glass.accent,
                        trackColor = glass.accent.copy(.14f), strokeWidth = 3.dp
                    )
                } else {
                    ScanProgressRing(glass, Modifier.fillMaxSize(), 3.dp)
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = if (preparing) {
                    "${Strings.get("loading_covers", language)}  ${startup.prepared} / ${startup.total}"
                } else Strings.get("scanning", language),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                color = glass.textPrimary
            )
        }
    }
}

// Дуга видна уже в первом кадре, даже при очень быстром чтении кэша.
@Composable
internal fun ScanProgressRing(glass: GlassPalette, modifier: Modifier, strokeWidth: Dp) {
    val rotation = if (LocalGlassAccessibility.current.reduceMotion) null else
        rememberInfiniteTransition(label = "scan").animateFloat(
            0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)),
            label = "scanRotation"
        )
    Spacer(modifier.padding(strokeWidth / 2).progressSemantics().drawWithCache {
        val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round)
        val colors = Brush.sweepGradient(listOf(glass.accent, glass.iris, glass.accent))
        val track = glass.accent.copy(.14f)
        onDrawBehind {
            drawCircle(track, style = stroke)
            drawArc(colors, (rotation?.value ?: 0f) - 90f, 112f, false, style = stroke)
        }
    })
}
