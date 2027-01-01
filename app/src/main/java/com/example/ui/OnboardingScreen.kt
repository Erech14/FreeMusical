package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.example.ui.theme.AuroraBackground
import com.example.ui.theme.glassPalette
import com.example.ui.theme.solidSurface
import com.example.ui.components.RotatingVinyl
import com.example.ui.theme.glassSurface


/**
 * One slide of the first-launch onboarding wizard.
 *
 * @param icon       Glyph shown in the round badge at the top of the slide.
 * @param titleKey   [Strings] key of the slide headline.
 * @param descKey    [Strings] key of the slide subtitle.
 * @param bulletKeys [Strings] keys of the bullet points (may be empty).
 */
private data class OnboardingPage(
    val icon: ImageVector,
    val titleKey: String,
    val descKey: String,
    val bulletKeys: List<String>
)

private fun onboardingPages(): List<OnboardingPage> = listOf(
    OnboardingPage(
        icon = Icons.Default.MusicNote,
        titleKey = "onb_welcome_title",
        descKey = "onb_welcome_desc",
        bulletKeys = emptyList()
    ),
    OnboardingPage(
        icon = Icons.Default.FolderOpen,
        titleKey = "onb_access_title",
        descKey = "onb_access_desc",
        bulletKeys = listOf("onb_access_b1", "onb_access_b2", "onb_access_b3", "onb_access_b4")
    ),
    OnboardingPage(
        icon = Icons.Default.AudioFile,
        titleKey = "onb_files_title",
        descKey = "onb_files_desc",
        bulletKeys = listOf(
            "onb_files_b1", "onb_files_b2", "onb_files_b3", "onb_files_b4",
            "onb_files_b5", "onb_files_b6", "onb_files_b7"
        )
    ),
    OnboardingPage(
        icon = Icons.Default.PlayCircle,
        titleKey = "onb_player_title",
        descKey = "onb_player_desc",
        bulletKeys = listOf(
            "onb_player_b1", "onb_player_b2", "onb_player_b3",
            "onb_player_b4", "onb_player_b5", "onb_player_b6"
        )
    ),
    OnboardingPage(
        icon = Icons.AutoMirrored.Filled.QueueMusic,
        titleKey = "onb_playlists_title",
        descKey = "onb_playlists_desc",
        bulletKeys = listOf(
            "onb_playlists_b1", "onb_playlists_b2", "onb_playlists_b3",
            "onb_playlists_b4", "onb_playlists_b5"
        )
    ),
    OnboardingPage(
        icon = Icons.Default.Settings,
        titleKey = "onb_settings_title",
        descKey = "onb_settings_desc",
        bulletKeys = listOf(
            "onb_settings_b1", "onb_settings_b2", "onb_settings_b3",
            "onb_settings_b4", "onb_settings_b5", "onb_settings_b6"
        )
    )
)

/**
 * Full-screen, swipeable onboarding wizard explaining what each screen does and how
 * the app works with track files. Shown on first launch and re-openable from Settings.
 */
@Composable
fun OnboardingScreen(
    language: String,
    isDark: Boolean,
    onFinish: () -> Unit,
    onBackRequest: () -> Unit = onFinish,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBackRequest)
    val pages = remember { onboardingPages() }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()

    val glass = glassPalette(isDark)
    val contentColor = glass.textPrimary
    val secondaryColor = glass.textSecondary

    val currentPage = pagerState.currentPage
    val isLast = currentPage == pages.lastIndex
    val accent = glass.accent

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* consume taps so they don't leak to the UI under onboarding */ }
            .testTag("onboarding_screen")
    ) {
        AuroraBackground(isDark = isDark, modifier = Modifier.fillMaxSize())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        ) {
            // Top bar: progress hint + "Skip"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = Strings.get("onb_step", language)
                        .replace("%1", (currentPage + 1).toString())
                        .replace("%2", pages.size.toString()),
                    color = secondaryColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onFinish,
                    modifier = Modifier.testTag("onboarding_skip")
                ) {
                    Text(
                        text = Strings.get("onb_skip", language),
                        color = secondaryColor,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { pageIndex ->
                OnboardingPageContent(
                    page = pages[pageIndex],
                    language = language,
                    isDark = isDark,
                    contentColor = contentColor,
                    secondaryColor = secondaryColor
                )
            }

            // Step indicator dots
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                pages.indices.forEach { index ->
                    val selected = index == currentPage
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .height(8.dp)
                            .width(if (selected) 24.dp else 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) accent else glass.uncheckedTrack
                            )
                    )
                }
            }

            // Navigation buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (currentPage > 0) {
                    GlassActionButton(
                        text = Strings.get("onb_back", language),
                        onClick = { scope.launch { pagerState.animateScrollToPage(currentPage - 1) } },
                        palette = glass,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                }
                GlassActionButton(
                    text = if (isLast) Strings.get("onb_finish", language) else Strings.get("onb_next", language),
                    onClick = {
                        if (isLast) {
                            onFinish()
                        } else {
                            scope.launch { pagerState.animateScrollToPage(currentPage + 1) }
                        }
                    },
                    palette = glass,
                    primary = true,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .testTag("onboarding_next")
                )
            }
        }
    }
}

@Composable
private fun OnboardingPageContent(
    page: OnboardingPage,
    language: String,
    isDark: Boolean,
    contentColor: Color,
    secondaryColor: Color
) {
    val glass = glassPalette(isDark)
    val accent = glass.accent
    val welcome = page.bulletKeys.isEmpty()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (welcome) Arrangement.Center else Arrangement.Top
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        if (welcome) {
            Box(
                Modifier.widthIn(max = 276.dp).fillMaxWidth(.87f).aspectRatio(1f),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val radius = size.minDimension / 2
                    repeat(4) { i ->
                        drawCircle(accent.copy(.35f - .08f * i), radius * (.86f + i * .045f),
                            style = Stroke(1.dp.toPx()))
                    }
                }
                RotatingVinyl(isPlaying = false, modifier = Modifier.fillMaxSize(.8f))
            }
        } else {
            Box(Modifier.size(82.dp).glassSurface(CircleShape, glass),
                contentAlignment = Alignment.Center) {
                Icon(page.icon, null, tint = accent, modifier = Modifier.size(39.dp))
            }
        }
        Spacer(modifier = Modifier.height(if (welcome) 26.dp else 18.dp))
        Text(
            text = Strings.get(page.titleKey, language),
            color = contentColor,
            fontWeight = FontWeight.Bold,
            style = if (welcome) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = Strings.get(page.descKey, language),
            color = secondaryColor,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        if (page.bulletKeys.isNotEmpty()) {
            Spacer(modifier = Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .solidSurface(
                        shape = RoundedCornerShape(24.dp),
                        fill = glass.contentCard,
                        border = glass.contentCardBorder
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp)
                ) {
                    page.bulletKeys.forEach { key ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = Strings.get(key, language),
                                color = contentColor.copy(alpha = 0.92f),
                                fontSize = 14.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}
