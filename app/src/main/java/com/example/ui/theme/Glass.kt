package com.example.ui.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import androidx.compose.ui.graphics.Path

/**
 * Палитра «Tidal Prism»: глубокий midnight-фон с волнами
 * бирюзового, голубого и сиреневого света.
 *
 * ВАЖНО (правила Liquid Glass):
 * - стеклянные поверхности (`glassSurface`) допустимы ТОЛЬКО для навигации и
 *   плавающих контролов (тулбары, таб-бары, модальные окна, поповеры, FAB);
 * - контентные карточки, ячейки списков, поля ввода и фон — непрозрачные
 *   (`contentCard`, `inputFill`, `matteFill`);
 * - вложенные активные элементы делаются плотными/матовыми, без второго стекла.
 */
@Immutable
data class GlassPalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgBottom: Color,
    val cyan: Color,
    val iris: Color,
    val amber: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val glassFill: Color,
    val glassFillStrong: Color,
    val glassField: Color,
    val glassBorder: Color,
    val dialog: Color,
    val danger: Color,
    val success: Color,
    val uncheckedTrack: Color,
    // ——— Семантические цвета Liquid Glass ———
    /** Затемняющая подложка под стеклом (scrim) для контраста текста. */
    val scrim: Color,
    /** Базовая непрозрачность scrim под стеклом (0.30–0.35 в тёмной теме). */
    val glassScrimAlpha: Float,
    /** Непрозрачный фолбэк стекла при reduced transparency. */
    val glassFallback: Color,
    val glassFallbackBorder: Color,
    /** Непрозрачные контентные карточки и ячейки списков. */
    val contentCard: Color,
    val contentCardSelected: Color,
    val contentCardBorder: Color,
    /** Непрозрачные поля ввода. */
    val inputFill: Color,
    val inputBorder: Color,
    /** Плотные матовые/тонированные вложенные контролы и кнопки. */
    val matteFill: Color,
    val matteBorder: Color
) {
    val accentBrush: Brush
        get() = Brush.linearGradient(listOf(cyan, if (isDark) Color(0xFFA8E9FC) else Color(0xFF92D6FF), iris))

    val amberBrush: Brush
        get() = Brush.linearGradient(listOf(amber, Color(0xFFFF8E72)))

    /** Тёмный текст поверх яркого градиента cyan→iris (контраст AA в обеих темах). */
    val onAccentDark: Color
        get() = if (isDark) Color(0xFF04131C) else Color(0xFF06121C)
}

val DarkGlassPalette = GlassPalette(
    isDark = true,
    bgTop = Color(0xFF030509),
    bgBottom = Color(0xFF060A11),
    cyan = Color(0xFF88F2E0),
    iris = Color(0xFF91B6FF),
    amber = Color(0xFFFFB86B),
    textPrimary = Color(0xFFF3F6FF),
    textSecondary = Color(0xFFC9DAED),
    textMuted = Color(0xFFABBDD5),
    accent = Color(0xFF88F2E0),
    onAccent = Color(0xFF04131C),
    glassFill = Color.White.copy(alpha = 0.07f),
    glassFillStrong = Color.White.copy(alpha = 0.13f),
    glassField = Color(0xFF080C13),
    glassBorder = Color.White.copy(alpha = 0.18f),
    dialog = Color(0xFF0C111B),
    danger = Color(0xFFFF5C6C),
    success = Color(0xFF4BE38A),
    uncheckedTrack = Color(0xFF202B3A),
    scrim = Color.Black,
    glassScrimAlpha = 0.32f,
    glassFallback = Color(0xFF0C111B),
    glassFallbackBorder = Color(0xFF293341),
    contentCard = Color(0xFF0C111A),
    contentCardSelected = Color(0xFF112B32),
    contentCardBorder = Color(0xFF1B2431),
    inputFill = Color(0xFF080C13),
    inputBorder = Color(0xFF202B3A),
    matteFill = Color(0xFF131C28),
    matteBorder = Color(0xFF273446)
)

val LightGlassPalette = GlassPalette(
    isDark = false,
    bgTop = Color(0xFFEDF8FF),
    bgBottom = Color(0xFFDCE9F9),
    cyan = Color(0xFF77E3D8),
    iris = Color(0xFF8CB1FF),
    amber = Color(0xFFF59A4A),
    textPrimary = Color(0xFF0D1326),
    textSecondary = Color(0xFF344A63),
    textMuted = Color(0xFF50627C),
    accent = Color(0xFF006475),
    onAccent = Color.White,
    glassFill = Color.White.copy(alpha = 0.62f),
    glassFillStrong = Color.White.copy(alpha = 0.82f),
    glassField = Color.White,
    glassBorder = Color.White.copy(alpha = 0.9f),
    dialog = Color(0xFFF8FAFF),
    danger = Color(0xFFD43B4B),
    success = Color(0xFF1B8B4C),
    uncheckedTrack = Color(0xFFD8DEEC),
    scrim = Color.White,
    glassScrimAlpha = 0.44f,
    glassFallback = Color(0xFFF7FAFF),
    glassFallbackBorder = Color(0xFFD5DFF2),
    contentCard = Color(0xFFFFFFFF),
    contentCardSelected = Color(0xFFEEF8FF),
    contentCardBorder = Color(0xFFD7E1F1),
    inputFill = Color(0xFFFFFFFF),
    inputBorder = Color(0xFFC5D1E6),
    matteFill = Color(0xFFE7EEFB),
    matteBorder = Color(0xFFC9D6EC)
)

fun glassPalette(isDark: Boolean): GlassPalette =
    if (isDark) DarkGlassPalette else LightGlassPalette

// ───────────────────────────── Accessibilité ─────────────────────────────

/**
 * Настройки доступности, влияющие на Liquid Glass:
 * - [reduceTransparency] — система просит уменьшить прозрачность
 *   (`HIGH_TEXT_CONTRAST_KEY`): стекло заменяется плотным
 *   непрозрачным фоном, как `prefers-reduced-transparency: reduce` в Web;
 * - [reduceMotion] — анимации отключены (`ANIMATOR_DURATION_SCALE == 0`):
 *   пружинные сжатия и свечение при нажатии не запускаются,
 *   как `prefers-reduced-motion: reduce`.
 */
@Immutable
data class GlassAccessibility(
    val reduceTransparency: Boolean = false,
    val reduceMotion: Boolean = false
)

private const val HIGH_TEXT_CONTRAST_KEY = "high_text_contrast_enabled"

val LocalGlassAccessibility = staticCompositionLocalOf { GlassAccessibility() }

@Composable
fun rememberGlassAccessibility(): GlassAccessibility {
    val context = LocalContext.current
    var state by remember(context) { mutableStateOf(readGlassAccessibility(context)) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                state = readGlassAccessibility(context)
            }
        }
        val registered = runCatching {
            resolver.registerContentObserver(
                Settings.Secure.getUriFor(HIGH_TEXT_CONTRAST_KEY),
                false,
                observer
            )
            resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                observer
            )
            true
        }.getOrDefault(false)
        onDispose {
            if (registered) runCatching { resolver.unregisterContentObserver(observer) }
        }
    }
    return state
}

private fun readGlassAccessibility(context: Context): GlassAccessibility {
    val resolver = context.contentResolver
    val highContrast = runCatching {
        Settings.Secure.getInt(
            resolver,
            HIGH_TEXT_CONTRAST_KEY,
            0
        ) == 1
    }.getOrDefault(false)
    val animatorScale = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    return GlassAccessibility(
        reduceTransparency = highContrast,
        reduceMotion = animatorScale == 0f
    )
}

/** Провайдер доступности; встраивается в корневую тему приложения. */
@Composable
fun ProvideGlassAccessibility(content: @Composable () -> Unit) {
    val accessibility = rememberGlassAccessibility()
    CompositionLocalProvider(LocalGlassAccessibility provides accessibility, content = content)
}

/**
 * Пружинная спецификация для появления/переключений. При reduced motion
 * заменяется на `snap()` — анимации полностью отключаются.
 */
fun <T> glassSpringSpec(
    reduceMotion: Boolean,
    dampingRatio: Float = 0.9f,
    stiffness: Float = 420f
): FiniteAnimationSpec<T> =
    if (reduceMotion) snap() else spring(dampingRatio = dampingRatio, stiffness = stiffness)

/**
 * Световые волны повторяют дорожки диска. Геометрия кэшируется до смены
 * размеров экрана или темы, в покое фон не запрашивает кадры.
 */
@Composable
fun AuroraBackground(isDark: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.aurora(isDark))
}

@Composable
internal fun Modifier.aurora(isDark: Boolean): Modifier {
    val p = glassPalette(isDark)
    val quiet = LocalGlassAccessibility.current.reduceTransparency
    return background(Brush.verticalGradient(listOf(p.bgTop, p.bgBottom)))
        .drawWithCache {
            val w = size.width
            val h = size.height
            val span = size.maxDimension
            fun glow(x: Float, y: Float, color: Color, strength: Float) = Brush.radialGradient(
                listOf(color.copy(alpha = strength), color.copy(alpha = 0f)),
                Offset(w * x, h * y), span * 0.62f
            )
            val sky = glow(0.9f, 0.02f, Color(0xFF5475ED), if (isDark) .21f else .31f)
            val tide = glow(0.02f, .29f, Color(0xFF00AFAE), if (isDark) .14f else .24f)
            val depth = glow(.86f, .98f, Color(0xFF7861EF), if (isDark) .17f else .24f)
            fun wave(step: Float) = Path().apply {
                moveTo(-.1f * w, (.38f + step * .14f) * h)
                cubicTo(.26f * w, (.02f + step * .22f) * h,
                    .64f * w, (.46f - step * .24f) * h, 1.15f * w, (-.1f + step * .26f) * h)
            }
            val lines = List(13) { wave(it / 12f) }
            val ribbon = wave(0f).apply {
                lineTo(w * 1.15f, h)
                lineTo(-.1f * w, h)
                close()
            }
            val caustic = Brush.linearGradient(listOf(
                p.cyan.copy(.03f), Color.White.copy(if (isDark) .09f else .56f),
                p.iris.copy(.07f), Color.White.copy(.4f)
            ), Offset.Zero, Offset(w, h * .18f))
            val veil = Brush.verticalGradient(listOf(
                Color.White.copy(if (isDark) .046f else .44f), p.bgTop.copy(0f)
            ), endY = h * .51f)
            onDrawBehind {
                if (!quiet) {
                    drawRect(sky)
                    drawRect(tide)
                    drawRect(depth)
                    drawPath(ribbon, veil)
                    lines.forEachIndexed { index, path ->
                        drawPath(path, caustic, alpha = if (index == 0) 1f else .35f - index * .026f,
                            style = Stroke(if (index == 0) 1.dp.toPx() else .55.dp.toPx()))
                    }
                }
            }
        }
}

// ───────────────────────────── Стеклянные поверхности ─────────────────────────────

/**
 * Стеклянная панель для навигации и плавающих контролов.
 *
 * Оптика (адаптация Liquid Glass для Android/Compose):
 * - затемняющий scrim 30–35% в тёмной теме (защита контраста WCAG AA);
 * - полупрозрачная градиентная заливка + тонировка акцентом;
 * - мениск/преломление: внутренняя световая кромка (inset-подобный блик);
 * - specular rim: внутренний блик сверху/слева 0.4 и мягкий рефлекс
 *   снизу/справа 0.12 + тонкий градиентный бордер 1dp;
 * - фолбэк при reduced transparency: плотный непрозрачный фон.
 */
@Composable
fun Modifier.glassSurface(
    shape: Shape = RoundedCornerShape(24.dp),
    palette: GlassPalette = DarkGlassPalette,
    emphasis: Float = 1f,
    accentTint: Color? = null,
    borderWidth: Dp = 1.dp
): Modifier {
    val accessibility = LocalGlassAccessibility.current
    if (accessibility.reduceTransparency) {
        return this
            .clip(shape)
            .background(palette.glassFallback, shape)
            .border(borderWidth, palette.glassFallbackBorder, shape)
    }

    val tint = accentTint ?: palette.accent
    val topAlpha = (if (palette.isDark) 0.095f else 0.58f) * emphasis
    val midAlpha = (if (palette.isDark) 0.028f else 0.36f) * emphasis
    val bottomAlpha = (if (palette.isDark) 0.048f else 0.44f) * emphasis
    val tintAlpha = (if (palette.isDark) .05f else .08f) * emphasis
    val rimTop = if (palette.isDark) 0.88f else 1f
    val rimMid = if (palette.isDark) 0.10f else 0.42f
    val rimBottom = if (palette.isDark) 0.58f else 0.95f
    val tintRim = if (palette.isDark) 0.28f else 0.22f
    val scrimBase = palette.glassScrimAlpha

    return this
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val scrimAlpha = (scrimBase * (0.94f + 0.06f * emphasis)).coerceIn(
                if (palette.isDark) 0.30f else 0.40f,
                if (palette.isDark) 0.35f else 0.82f
            )
            val bodyBrush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = topAlpha.coerceAtMost(0.9f)),
                    tint.copy(alpha = tintAlpha),
                    Color.White.copy(alpha = midAlpha.coerceAtMost(0.8f)),
                    Color.White.copy(alpha = bottomAlpha.coerceAtMost(0.85f))
                )
            )
            val borderBrush = Brush.sweepGradient(
                0f to tint.copy(tintRim),
                .09f to Color.White.copy(rimBottom),
                .27f to Color.White.copy(rimMid),
                .46f to tint.copy(tintRim),
                .56f to Color.White.copy(rimTop),
                .73f to Color.White.copy(rimMid),
                .93f to Color.White.copy(rimBottom),
                1f to tint.copy(tintRim)
            )
            // Внутренний блик (мениск): ярче сверху/слева, мягче снизу/справа.
            val innerRimBrush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (palette.isDark) 0.26f else 0.85f),
                    Color.White.copy(alpha = 0.02f),
                    Color.White.copy(alpha = if (palette.isDark) 0.06f else 0.30f)
                )
            )
            val bloomBrush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (palette.isDark) 0.045f else 0.36f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.12f, 0f),
                radius = size.width * 0.75f
            )
            val inset = 1.5.dp.toPx()
            val innerOutline = if (size.width > inset * 2 && size.height > inset * 2) {
                shape.createOutline(
                    Size(size.width - inset * 2, size.height - inset * 2),
                    layoutDirection,
                    this
                )
            } else {
                null
            }
            val innerStroke = 1.dp.toPx()
            val borderStroke = borderWidth.toPx() * 2f

            onDrawBehind {
                // 1. Scrim для контраста поверх яркого фона/контента.
                drawOutline(outline, palette.scrim.copy(alpha = scrimAlpha))
                // 2. Полупрозрачная градиентная заливка стекла.
                drawOutline(outline, bodyBrush)
                // 3. Мягкий блик в верхней левой части (specular bloom).
                drawRect(brush = bloomBrush)
                // 4. Мениск / преломление по внутреннему краю.
                if (innerOutline != null) {
                    translate(inset, inset) {
                        drawOutline(innerOutline, innerRimBrush, style = Stroke(width = innerStroke))
                    }
                }
                // 5. Тонкий градиентный бордер 1dp.
                drawOutline(outline, borderBrush, style = Stroke(width = borderStroke))
            }
        }
}

/** Плотная тонировка сохраняет контраст, даже если за диалогом есть обложка. */
@Composable
fun Modifier.glassDialog(palette: GlassPalette): Modifier {
    val shape = RoundedCornerShape(28.dp)
    return background(palette.dialog.copy(.92f), shape)
        .glassSurface(shape, palette, emphasis = .78f)
}

/** Стеклянная «пилюля» / круглая кнопка (только для плавающих контролов). */
@Composable
fun Modifier.glassPill(
    palette: GlassPalette,
    emphasis: Float = 1.1f,
    accentTint: Color? = null
): Modifier = glassSurface(
    shape = RoundedCornerShape(50),
    palette = palette,
    emphasis = emphasis,
    accentTint = accentTint
)

/**
 * Непрозрачная поверхность для контента: карточек, ячеек списков, полей.
 * Стекло здесь запрещено правилами — только чёткая матовая заливка и бордер.
 */
fun Modifier.solidSurface(
    shape: Shape,
    fill: Color,
    border: Color,
    borderWidth: Dp = 1.dp
): Modifier = this
    .clip(shape)
    .background(fill, shape)
    .border(borderWidth, border, shape)

/**
 * Микро-взаимодействие нажатия (правило Liquid Glass):
 * - пружинное сжатие `scale(0.97)` (никаких линейных transition);
 * - локальное свечение в точке касания;
 * - при reduced motion анимации отключены.
 *
 * Модификатор только наблюдает события в Initial-проходе и не потребляет их,
 * поэтому спокойно сочетается с `.clickable { ... }`.
 */
@Composable
fun Modifier.glassPress(
    enabled: Boolean = true,
    pressedScale: Float = 0.97f,
    glowColor: Color? = null
): Modifier {
    val accessibility = LocalGlassAccessibility.current
    val pressed = remember { mutableStateOf(false) }
    val pressPosition = remember { mutableStateOf(Offset.Zero) }
    val resolvedGlow = glowColor ?: Color.White

    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed.value && !accessibility.reduceMotion) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 650f),
        label = "glass_press_scale"
    )
    val glow by animateFloatAsState(
        targetValue = if (enabled && pressed.value && !accessibility.reduceMotion) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 520f),
        label = "glass_press_glow"
    )

    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.pressed }
                        pressed.value = change != null
                        if (change != null) pressPosition.value = change.position
                    }
                }
            } finally {
                pressed.value = false
            }
        }
        .drawWithContent {
            drawContent()
            if (glow > 0.01f) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            resolvedGlow.copy(alpha = 0.30f * glow),
                            resolvedGlow.copy(alpha = 0f)
                        ),
                        center = pressPosition.value,
                        radius = max(size.width, size.height) * 0.65f
                    )
                )
            }
        }
}
