package com.example

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.graphics.BitmapFactory
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Проверяет, что Compose + Roborazzi реально рендерят тёмную тему: текст
 * присутствует, фон тёмный, а акцентный цвет заголовка отличается от фона.
 * Раньше тест только сохранял PNG и ничего не проверял.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class ThemeScreenshotTest {

  @get:Rule val composeTestRule = createComposeRule()

  @OptIn(ExperimentalRoborazziApi::class)
  @Test
  fun dark_theme_is_rendered_and_verified() {
    composeTestRule.setContent {
      MyApplicationTheme(appTheme = 0, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
          Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            Text(
              text = "FreeMusical",
              style = MaterialTheme.typography.headlineMedium,
              color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Text(
              text = "Сейчас слушаю:",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onBackground
            )
            Text(
              text = "Linkin Park - Numb",
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onBackground
            )
          }
        }
      }
    }

    composeTestRule.onNodeWithText("FreeMusical").assertExists()
    composeTestRule.onNodeWithText("Linkin Park - Numb").assertExists()

    // Roborazzi пишет PNG только когда включён режим записи. При прямом запуске
    // `testDebugUnitTest` Gradle-плагин не выставляет его, поэтому задаём явно.
    val relativePath = "build/outputs/roborazzi/theme_verify.png"
    File(relativePath).parentFile?.mkdirs()
    composeTestRule.onRoot().captureRoboImage(
      filePath = relativePath,
      roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
    )
    val output = File(relativePath)
    assertTrue("Скриншот не сохранён", output.length() > 0L)
    val bitmap = BitmapFactory.decodeFile(output.absolutePath)
    org.junit.Assert.assertNotNull("Скриншот не читается", bitmap)
    bitmap ?: return

    // Тёмная тема: пиксель в углу (фон) заметно темнее белого.
    val background = bitmap.getPixel(2, 2)
    val red = ((background shr 16) and 0xFF) / 255f
    val green = ((background shr 8) and 0xFF) / 255f
    val blue = (background and 0xFF) / 255f
    val luminance = 0.2126f * red + 0.7152f * green + 0.0722f * blue
    assertTrue("Ожидался тёмный фон, получено ${Integer.toHexString(background)}", luminance < 0.35f)

    // В кадре есть пиксели, отличные от фона (текст/акцент).
    var differs = false
    loop@ for (y in 0 until bitmap.height step 8) {
      for (x in 0 until bitmap.width step 8) {
        if (bitmap.getPixel(x, y) != background) {
          differs = true
          break@loop
        }
      }
    }
    assertTrue("Рендер выглядит пустым: все пиксели совпадают с фоном", differs)
  }
}
