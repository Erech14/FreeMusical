import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
}

// Локальный файл с параметрами подписи. В репозиторий не коммитится.
// providers.fileContents учитывается Gradle configuration cache, поэтому смена
// пароля в keystore.properties корректно инвалидирует кэш.
val keystoreProperties = providers.fileContents(
  rootProject.layout.projectDirectory.file("keystore.properties")
).asText.orElse("").map { text ->
  Properties().apply {
    if (text.isNotBlank()) text.reader().use { load(it) }
  }
}.get()

// Приоритет: переменные окружения (CI) -> keystore.properties (локально).
val signingProperty: (String, String) -> String? = { envName, propertyName ->
  providers.environmentVariable(envName).orNull?.takeIf { it.isNotBlank() }
    ?: keystoreProperties.getProperty(propertyName)?.takeIf { it.isNotBlank() }
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "erech14.freemusical.app"
    minSdk = 24
    targetSdk = 36
    versionCode = 52
    versionName = "3.2.0"
    ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  flavorDimensions += "features"
  productFlavors {
    create("withAi") { dimension = "features" }
    create("standard") { dimension = "features" }
  }

  signingConfigs {
    // Параметры подписи берутся из окружения или из keystore.properties (оба варианта
    // не попадают в git). Если их нет, release-сборка будет неподписанной.
    create("release") {
      signingProperty("KEYSTORE_PATH", "storeFile")?.let { storeFile = file(it) }
      storePassword = signingProperty("STORE_PASSWORD", "storePassword")
      keyAlias = signingProperty("KEY_ALIAS", "keyAlias") ?: "upload"
      keyPassword = signingProperty("KEY_PASSWORD", "keyPassword")
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

// Плагин exteraGram лежит рядом с исходниками репозитория и пакуется в APK как
// asset через сгенерированную папку — без дублирования файла в src/main/assets.
val syncExteragramPluginAsset = tasks.register<SyncExteragramPluginAsset>("syncExteragramPluginAsset") {
  sourceFile.set(
    rootProject.layout.projectDirectory.file("exteragram-plugin/freemusical_now_playing.plugin")
  )
}

androidComponents {
  onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(
      syncExteragramPluginAsset,
      SyncExteragramPluginAsset::outputDir
    )
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.nanohttpd)
  "withAiImplementation"(libs.onnxruntime)
  "withAiImplementation"(libs.androidx.work.runtime)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  "testWithAiImplementation"(libs.androidx.work.testing)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
}

/**
 * Копирует исходник плагина exteraGram (Python, расширение `.plugin`) в сгенерированный каталог assets.
 * Так в APK попадает ровно один файл, а исходник остаётся в `exteragram-plugin/`.
 */
abstract class SyncExteragramPluginAsset : DefaultTask() {
  @get:InputFile
  abstract val sourceFile: RegularFileProperty

  @get:OutputDirectory
  abstract val outputDir: DirectoryProperty

  @TaskAction
  fun sync() {
    val targetDir = outputDir.get().asFile.resolve("exteragram-plugin")
    // Удаляем старые копии, чтобы после смены расширения (.py → .plugin)
    // в assets не оставался устаревший файл.
    targetDir.deleteRecursively()
    targetDir.mkdirs()
    sourceFile.get().asFile.copyTo(
      targetDir.resolve("freemusical_now_playing.plugin"),
      overwrite = true
    )
  }
}
