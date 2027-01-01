package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.glassPalette
import com.example.ui.theme.glassPress
import com.example.ui.theme.glassSurface
import com.example.ui.theme.solidSurface

/**
 * Набор цветов экрана настроек и его подменю. Тёмная тема сохраняет привычный
 * «стеклянный» вид плеера, светлая — использует светлые карточки и тёмный текст.
 */
data class SettingsPalette(
    val isDark: Boolean,
    val accent: Color,
    val onAccent: Color,
    val background: Color,
    val card: Color,
    val button: Color,
    val dialog: Color,
    val field: Color,
    val topBar: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val border: Color,
    val danger: Color,
    val success: Color,
    val uncheckedTrack: Color
) {
    val iconBackground: Color
        get() = accent.copy(alpha = if (isDark) 0.15f else 0.12f)
}

@Composable
fun settingsPalette(isDark: Boolean): SettingsPalette {
    val glass = glassPalette(isDark)
    return SettingsPalette(
        isDark = isDark,
        accent = glass.accent,
        onAccent = glass.onAccent,
        // Контент настроек — непрозрачный и чёткий; стекло используется только
        // для плавающего тулбара и кнопки «назад» (навигационный слой).
        background = Color.Transparent,
        card = glass.contentCard,
        button = glass.matteFill,
        dialog = glass.dialog,
        field = glass.inputFill,
        topBar = Color.Transparent,
        textPrimary = glass.textPrimary,
        textSecondary = glass.textSecondary,
        border = glass.contentCardBorder,
        danger = glass.danger,
        success = glass.success,
        uncheckedTrack = glass.uncheckedTrack
    )
}

@Composable
fun SettingsSection(
    title: String,
    palette: SettingsPalette,
    modifier: Modifier = Modifier
) {
    Text(
        text = title,
        color = palette.textSecondary,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
        modifier = modifier.padding(start = 12.dp, top = 18.dp, bottom = 8.dp)
    )
}

@Composable
fun SettingsCard(
    palette: SettingsPalette,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .solidSurface(
                shape = RoundedCornerShape(24.dp),
                fill = palette.card,
                border = palette.border
            ),
        content = content
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsRow(
    icon: ImageVector,
    title: String,
    palette: SettingsPalette,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = onClick != null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .glassPress(pressedScale = 0.97f, glowColor = palette.accent)
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .heightIn(min = 58.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(palette.iconBackground),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    modifier = if (value != null) Modifier.padding(end = 8.dp) else Modifier
                )
                if (value != null) {
                    Text(text = value, color = palette.accent, fontSize = 13.sp, lineHeight = 20.sp)
                }
            }
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
        if (showChevron) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun SettingsDivider(palette: SettingsPalette) {
    HorizontalDivider(
        modifier = Modifier.padding(start = 62.dp, end = 14.dp),
        thickness = 0.5.dp,
        color = palette.border
    )
}

/**
 * Плавающий стеклянный тулбар (навигационный слой). Внутренние кнопки —
 * плотные матовые, без вложенного стекла.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FloatingGlassTopBar(
    palette: SettingsPalette,
    onBack: () -> Unit,
    backContentDescription: String,
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val glass = glassPalette(palette.isDark)
    TopAppBar(
        title = title,
        navigationIcon = {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(palette.button)
                    .border(1.dp, palette.border, CircleShape)
                    .glassPress(glowColor = palette.accent)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = backContentDescription,
                    tint = palette.textPrimary
                )
            }
        },
        actions = actions,
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        modifier = modifier
            .statusBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 4.dp)
            .fillMaxWidth()
            .glassSurface(
                shape = RoundedCornerShape(24.dp),
                palette = glass,
                emphasis = 1.05f
            )
    )
}

@Composable
fun SettingsSubmenuScaffold(
    title: String,
    palette: SettingsPalette,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backContentDescription: String = "Back",
    content: @Composable (PaddingValues) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
    ) {
        FloatingGlassTopBar(
            palette = palette,
            onBack = onBack,
            backContentDescription = backContentDescription,
            title = {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp
                )
            }
        )
        content(PaddingValues(0.dp))
    }
}
