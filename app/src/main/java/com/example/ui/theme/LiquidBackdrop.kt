package com.example.ui.theme

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ui.Logger

/** Записываем только нижний слой. Панель и её текст никогда не попадают в источник. */
@Stable
internal class LiquidBackdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

@Composable
internal fun rememberLiquidBackdrop(enabled: Boolean): LiquidBackdrop? {
    if (!enabled || Build.VERSION.SDK_INT < 31 ||
        LocalGlassAccessibility.current.reduceTransparency || !LocalView.current.isHardwareAccelerated
    ) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidBackdrop(layer) }
}

internal fun Modifier.backdropSource(source: LiquidBackdrop?): Modifier {
    if (source == null) return this
    return onGloballyPositioned { source.origin = it.positionInRoot() }
        .drawWithContent {
            source.layer.record { this@drawWithContent.drawContent() }
            drawLayer(source.layer)
        }
}

@Composable
internal fun BoxScope.DockBackdrop(source: LiquidBackdrop?, palette: GlassPalette) {
    if (source == null || Build.VERSION.SDK_INT < 31) {
        Box(Modifier.matchParentSize().background(palette.glassFallback))
    } else {
        BlurredBackdrop(source, refracting = true)
    }
}

/** Более слабое размытие в шапке сохраняет силуэты обложек и строк.
 * Маска плавно убирает эффект у нижней границы кнопок. */
@Composable
internal fun BoxScope.LibraryHeaderBackdrop(source: LiquidBackdrop?, palette: GlassPalette) {
    val opaque = LocalGlassAccessibility.current.reduceTransparency
    val shade = when {
        opaque -> 1f
        source == null -> .72f
        palette.isDark -> .26f
        else -> .34f
    }
    Box(
        Modifier.matchParentSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val tint = Brush.verticalGradient(
                    0f to palette.bgTop.copy(if (opaque) 1f else .88f),
                    .32f to palette.bgTop.copy(shade),
                    1f to palette.bgBottom.copy(shade)
                )
                val fade = Brush.verticalGradient(
                    listOf(Color.Black, Color.Transparent),
                    startY = (size.height - 14.dp.toPx()).coerceAtLeast(0f),
                    endY = size.height.coerceAtLeast(1f)
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(tint)
                    if (!opaque) drawRect(fade, blendMode = BlendMode.DstIn)
                }
            }
    ) {
        if (source != null && Build.VERSION.SDK_INT >= 31) {
            BlurredBackdrop(source, refracting = false)
        }
    }
}

/** Второй проход ограничен размером панели. Содержимое списка не копируется в Bitmap. */
@RequiresApi(31)
@Composable
private fun BoxScope.BlurredBackdrop(source: LiquidBackdrop, refracting: Boolean) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var extent by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current.density
    val effect = remember(extent, density, refracting) {
        val radius = (if (refracting) 9f else 3.5f) * density
        val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
        if (refracting && Build.VERSION.SDK_INT >= 33 && extent.width > 0 && extent.height > 0) {
            try {
                refract(extent, density, blur).asComposeRenderEffect()
            } catch (e: IllegalArgumentException) {
                Logger.warn("Преломление недоступно, оставлено размытие: ${e.message}", tag = "UI")
                blur.asComposeRenderEffect()
            }
        } else blur.asComposeRenderEffect()
    }
    Box(
        Modifier.matchParentSize()
            .onGloballyPositioned {
                origin = it.positionInRoot()
                extent = it.size
            }
            .graphicsLayer { renderEffect = effect }
            .drawWithContent {
                val offset = source.origin - origin
                translate(offset.x, offset.y) { drawLayer(source.layer) }
            }
    )
}

@RequiresApi(33)
private fun refract(size: IntSize, density: Float, blur: RenderEffect): RenderEffect {
    // Расстояние до скруглённого края задаёт кривизну линзы. Центр остаётся плоским.
    val shader = RuntimeShader("""
        uniform shader backdrop;
        uniform float2 halfSize;
        uniform float dp;
        half4 main(float2 p) {
            float r = min(32.0 * dp, min(halfSize.x, halfSize.y));
            float2 v = p - halfSize;
            float2 q = abs(v) - halfSize + r;
            float2 edge = max(q, float2(0.0));
            float d = r - length(edge) - min(max(q.x, q.y), 0.0);
            float2 n = sign(v) * edge / max(length(edge), 0.001);
            float bend = 1.0 - smoothstep(0.0, 15.0 * dp, d);
            float2 lens = p - n * bend * 8.0 * dp;
            half4 c = backdrop.eval(lens);
            c.r = backdrop.eval(lens - n * bend * dp).r;
            c.b = backdrop.eval(lens + n * bend * dp).b;
            return c;
        }
    """.trimIndent())
    shader.setFloatUniform("halfSize", size.width / 2f, size.height / 2f)
    shader.setFloatUniform("dp", density)
    return RenderEffect.createChainEffect(
        RenderEffect.createRuntimeShaderEffect(shader, "backdrop"), blur
    )
}
