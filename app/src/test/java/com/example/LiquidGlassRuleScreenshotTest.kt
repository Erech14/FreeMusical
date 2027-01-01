package com.example

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.GlassActionButton
import com.example.ui.theme.AuroraBackground
import com.example.ui.theme.DarkGlassPalette
import com.example.ui.theme.GlassAccessibility
import com.example.ui.theme.GlassPalette
import com.example.ui.theme.LocalGlassAccessibility
import com.example.ui.theme.LightGlassPalette
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.glassPalette
import com.example.ui.theme.glassSurface
import com.example.ui.theme.solidSurface
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.max
import kotlin.math.min

/**
 * Проверяет правила Liquid Glass:
 * - стекло только на навигации/плавающих контролах, контент непрозрачный;
 * - тёмная тема использует scrim 30–35% под стеклом;
 * - контраст текста на контентных карточках не ниже WCAG AA (4.5:1);
 * - рендерит репрезентативный экран для визуальной проверки скриншота.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class LiquidGlassRuleScreenshotTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun liquid_glass_palette_follows_layer_and_contrast_rules() {
    assertTrue("Стеклянный scrim должен быть 30–35%", DarkGlassPalette.glassScrimAlpha in 0.30f..0.35f)
    assertTrue("Контентная карточка должна быть непрозрачной", DarkGlassPalette.contentCard.alpha == 1f)
    assertTrue("Поле ввода должно быть непрозрачным", DarkGlassPalette.inputFill.alpha == 1f)
    assertTrue("Матовый вложенный контрол должен быть непрозрачным", DarkGlassPalette.matteFill.alpha == 1f)

    listOf(DarkGlassPalette, LightGlassPalette).forEach { palette ->
      val surfaces = listOf(
        "contentCard" to palette.contentCard,
        "contentCardSelected" to palette.contentCardSelected,
        "inputFill" to palette.inputFill,
        "matteFill" to palette.matteFill,
        "glassFallback" to palette.glassFallback
      )
      rows.forEach { row ->
        surfaces.forEach { (name, bg) ->
          val ratio = contrastRatio(palette.textPrimary, bg)
          assertTrue(
            "${palette.isDark}/${row.first}/$name: контраст ${"%.2f".format(ratio)} < 4.5",
            ratio >= 4.5f
          )
        }
      }
      listOf("contentCard" to palette.contentCard, "matteFill" to palette.matteFill).forEach { (name, bg) ->
        assertTrue(
          "${palette.isDark}/textSecondary/$name: контраст ниже 4.5",
          contrastRatio(palette.textSecondary, bg) >= 4.5f
        )
      }
    }
  }

  @OptIn(ExperimentalRoborazziApi::class)
  @Test
  fun liquid_glass_screen_is_rendered() {
    composeTestRule.setContent {
      MyApplicationTheme(appTheme = 0, dynamicColor = false) {
        LiquidGlassMockScreen()
      }
    }

    val relativePath = "build/outputs/roborazzi/liquid_glass_rules.png"
    File(relativePath).parentFile?.mkdirs()
    composeTestRule.onRoot().captureRoboImage(
      filePath = relativePath,
      roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
    )
    val output = File(relativePath)
    assertTrue("Скриншот не сохранён", output.length() > 0L)
    val bitmap = android.graphics.BitmapFactory.decodeFile(output.absolutePath)
    assertNotNull("Скриншот не читается", bitmap)
  }

  @OptIn(ExperimentalRoborazziApi::class)
  @Test
  fun reduced_transparency_uses_opaque_glass_fallback() {
    composeTestRule.setContent {
      CompositionLocalProvider(
        LocalGlassAccessibility provides GlassAccessibility(reduceTransparency = true)
      ) {
        Box(
          modifier = Modifier
            .size(160.dp)
            .glassSurface(
              shape = RoundedCornerShape(24.dp),
              palette = DarkGlassPalette,
              emphasis = 1.2f
            )
        )
      }
    }
    val relativePath = "build/outputs/roborazzi/liquid_glass_reduced_transparency.png"
    File(relativePath).parentFile?.mkdirs()
    composeTestRule.onRoot().captureRoboImage(
      filePath = relativePath,
      roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
    )
    val bitmap = android.graphics.BitmapFactory.decodeFile(File(relativePath).absolutePath)
    assertNotNull("Скриншот fallback не читается", bitmap)
    bitmap ?: return
    val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
    val expected = DarkGlassPalette.glassFallback
    fun channel(c: Float) = (c * 255f).toInt()
    val er = channel(expected.red)
    val eg = channel(expected.green)
    val eb = channel(expected.blue)
    val pr = (pixel shr 16) and 0xFF
    val pg = (pixel shr 8) and 0xFF
    val pb = pixel and 0xFF
    assertTrue(
      "Ожидался непрозрачный fallback #${Integer.toHexString(pixel)}",
      kotlin.math.abs(pr - er) <= 3 && kotlin.math.abs(pg - eg) <= 3 && kotlin.math.abs(pb - eb) <= 3
    )
  }

  private val rows = listOf(
    "Numb" to "Linkin Park",
    "In the End" to "Linkin Park",
    "Until It Breaks" to "Linkin Park"
  )

  @Composable
  private fun LiquidGlassMockScreen() {
    val isDark = true
    val glass = glassPalette(isDark)
    Box(modifier = Modifier.fillMaxSize()) {
      AuroraBackground(isDark = isDark, modifier = Modifier.fillMaxSize())
      Column(
        modifier = Modifier
          .fillMaxSize()
          .statusBarsPadding()
          .navigationBarsPadding()
          .padding(horizontal = 16.dp)
      ) {
        Spacer(Modifier.height(8.dp))
        // Поле ввода: непрозрачное, без стекла.
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(
            modifier = Modifier
              .weight(1f)
              .height(52.dp)
              .solidSurface(
                shape = RoundedCornerShape(20.dp),
                fill = glass.inputFill,
                border = glass.inputBorder
              )
              .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Поиск треков…", color = glass.textMuted, fontSize = 14.sp)
          }
          Spacer(Modifier.width(8.dp))
          Box(
            modifier = Modifier
              .size(50.dp)
              .clip(CircleShape)
              .background(glass.matteFill)
              .border(1.dp, glass.matteBorder, CircleShape),
            contentAlignment = Alignment.Center
          ) {
            Text("↻", color = glass.accent, fontSize = 20.sp)
          }
        }
        Spacer(Modifier.height(12.dp))
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          GlassActionButton(
            text = "По порядку",
            onClick = {},
            palette = glass,
            floating = true
          )
          GlassActionButton(
            text = "Вразброс",
            onClick = {},
            palette = glass,
            floating = true
          )
        }
        Spacer(Modifier.height(14.dp))
        Text(
          text = "ТРЕКИ",
          color = glass.textSecondary,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          letterSpacing = 1.sp
        )
        Spacer(Modifier.height(8.dp))
        // Контент: непрозрачные карточки/ячейки списка.
        Column(
          modifier = Modifier.fillMaxWidth().weight(1f),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          rows.forEachIndexed { index, (title, artist) ->
            val selected = index == 0
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .solidSurface(
                  shape = RoundedCornerShape(24.dp),
                  fill = if (selected) glass.contentCardSelected else glass.contentCard,
                  border = if (selected) glass.accent.copy(alpha = 0.6f) else glass.contentCardBorder
                )
                .padding(12.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Box(
                modifier = Modifier
                  .size(50.dp)
                  .clip(RoundedCornerShape(16.dp))
                  .background(glass.matteFill),
                contentAlignment = Alignment.Center
              ) {
                Text("♫", color = glass.accent, fontSize = 20.sp)
              }
              Spacer(Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = title,
                  color = if (selected) glass.accent else glass.textPrimary,
                  fontWeight = FontWeight.SemiBold,
                  fontSize = 15.sp
                )
                Spacer(Modifier.height(3.dp))
                Text(text = artist, color = glass.textMuted, fontSize = 12.sp)
              }
            }
          }
          Spacer(Modifier.weight(1f))
          // Навигация: плавающая стеклянная нижняя капсула.
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .glassSurface(
                shape = RoundedCornerShape(32.dp),
                palette = glass,
                emphasis = 1.35f,
                accentTint = glass.cyan
              )
              .padding(bottom = 8.dp)
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Box(
                modifier = Modifier
                  .size(48.dp)
                  .clip(RoundedCornerShape(18.dp))
                  .background(glass.matteFill),
                contentAlignment = Alignment.Center
              ) {
                Text("♪", color = glass.accent)
              }
              Spacer(Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text("Numb", color = glass.textPrimary, fontWeight = FontWeight.SemiBold)
                Text("Linkin Park", color = glass.textSecondary, fontSize = 12.sp)
              }
              Box(
                modifier = Modifier
                  .size(42.dp)
                  .clip(CircleShape)
                  .background(glass.accentBrush),
                contentAlignment = Alignment.Center
              ) {
                Text("▶", color = glass.onAccentDark, fontSize = 14.sp)
              }
            }
            HorizontalDivider(
              color = glass.glassBorder.copy(alpha = 0.11f),
              modifier = Modifier.padding(horizontal = 16.dp)
            )
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
              horizontalArrangement = Arrangement.SpaceEvenly,
              verticalAlignment = Alignment.CenterVertically
            ) {
              listOf(
                "Главная" to "♪",
                "Плейлисты" to "≡",
                "Настройки" to "⚙"
              ).forEachIndexed { index, (label, icon) ->
                val active = index == 0
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                  Box(
                    modifier = Modifier
                      .height(34.dp)
                      .width(66.dp)
                      .clip(RoundedCornerShape(17.dp))
                      .then(if (active) Modifier.background(glass.accentBrush) else Modifier),
                    contentAlignment = Alignment.Center
                  ) {
                    Text(
                      text = icon,
                      color = if (active) glass.onAccentDark else glass.textSecondary
                    )
                  }
                  Spacer(Modifier.height(4.dp))
                  Text(
                    text = label,
                    color = if (active) glass.textPrimary else glass.textSecondary,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold
                  )
                }
              }
            }
          }
          Spacer(Modifier.height(16.dp))
        }
      }
    }
  }

  private fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
  }
}
