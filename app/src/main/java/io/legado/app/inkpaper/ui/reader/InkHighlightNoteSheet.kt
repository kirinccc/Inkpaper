package io.legado.app.inkpaper.ui.reader

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.data.entities.BookHighlight
import io.legado.app.help.HighlightStyle
import io.legado.app.inkpaper.design.InkTheme
import kotlin.math.roundToInt

/** 3 个纸墨预设色，落库 ARGB 与日/夜预览圆点色。 */
internal data class InkHighlightPreset(
    val fill: Int,
    val dayDot: Color,
    val nightDot: Color,
)

internal val inkHighlightPresets = listOf(
    InkHighlightPreset(0x33B54935, Color(0xFFB54935), Color(0xFFD96B52)),
    InkHighlightPreset(0x3345668A, Color(0xFF45668A), Color(0xFF749EC9)),
    InkHighlightPreset(0x332C5E53, Color(0xFF2C5E53), Color(0xFF5FA696)),
)

internal const val INK_DEFAULT_HIGHLIGHT_FILL = 0x33B54935

/** 8 个扩展柔彩色块。 */
internal val inkExtendedHighlightFills = listOf(
    0x33B8738A, 0x337D6B99, 0x33556E52, 0x334D8B94,
    0x339C6F52, 0x33627D98, 0x33706B63, 0x33C87D55,
)

internal fun inkHighlightStyle(fill: Int): HighlightStyle =
    HighlightStyle(fill = fill, fillShape = HighlightStyle.FillShape.ROUNDED)

internal fun inkOpaqueColor(fill: Int): Color = Color(fill).copy(alpha = 1f)

/** 色相 + 柔和透明度 -> 柔彩高亮 ARGB（保持低饱和、低对比，避免遮挡正文）。 */
internal fun inkSoftHighlightArgb(hue: Float, alpha: Float): Int {
    val h = hue.coerceIn(0f, 360f)
    val a = alpha.coerceIn(0.15f, 0.45f)
    return AndroidColor.HSVToColor(
        (a * 255f).roundToInt(),
        floatArrayOf(h, 0.38f, 0.62f),
    )
}

/**
 * 3 个纸墨预设色圆点 + 第 4 个 Palette 自定义选色按钮。
 * 每个圆点与按钮均保证 48.dp 触控热区。
 */
@Composable
internal fun InkHighlightPresetColorRow(
    selectedFill: Int,
    isNight: Boolean,
    onSelect: (Int) -> Unit,
    onOpenPicker: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = InkTheme.colors
    val customSelected = selectedFill !in inkHighlightPresets.map { it.fill } && selectedFill != 0
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        inkHighlightPresets.forEach { preset ->
            val dot = if (isNight) preset.nightDot else preset.dayDot
            val selected = selectedFill == preset.fill
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable { onSelect(preset.fill) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .then(
                            if (selected) {
                                Modifier.border(2.dp, colors.accent, CircleShape)
                            } else {
                                Modifier.border(0.5.dp, colors.line, CircleShape)
                            },
                        )
                        .padding(3.dp)
                        .clip(CircleShape)
                        .background(dot),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onOpenPicker),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .then(
                        if (customSelected) {
                            Modifier.border(2.dp, colors.accent, CircleShape)
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Palette,
                    contentDescription = "选择颜色",
                    tint = colors.ink,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        trailing()
    }
}

/**
 * 轻量 Compose 纸墨选色面板：8 个扩展柔彩色块 + 色相/透明度滑块 + 实时文字预览。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkHighlightColorPickerSheet(
    initialColor: Int = INK_DEFAULT_HIGHLIGHT_FILL,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
) {
    val colors = InkTheme.colors
    val haptic = LocalHapticFeedback.current
    val initialHsv = remember(initialColor) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialColor, it) }
    }
    var hue by remember(initialColor) {
        mutableFloatStateOf(if (initialHsv[1] > 0.01f) initialHsv[0] else 0f)
    }
    var alpha by remember(initialColor) {
        mutableFloatStateOf(
            (AndroidColor.alpha(initialColor) / 255f)
                .takeIf { it > 0f }
                ?.coerceIn(0.15f, 0.45f)
                ?: 0.20f,
        )
    }
    var pickedSwatch by remember(initialColor) {
        mutableStateOf(initialColor.takeIf { it in inkExtendedHighlightFills })
    }
    val sliderColor = inkSoftHighlightArgb(hue, alpha)
    val previewArgb = pickedSwatch ?: sliderColor

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "选择颜色",
                        color = colors.ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "柔和荧光底色，只留纸墨余韵",
                        color = colors.inkSecondary,
                        fontSize = 12.sp,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "关闭",
                        tint = colors.ink,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                inkExtendedHighlightFills.chunked(4).forEach { rowFills ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        rowFills.forEach { fill ->
                            val selected = pickedSwatch == fill
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        pickedSwatch = fill
                                        val hsv = FloatArray(3).also {
                                            AndroidColor.colorToHSV(fill, it)
                                        }
                                        hue = hsv[0]
                                        alpha = (AndroidColor.alpha(fill) / 255f)
                                            .coerceIn(0.15f, 0.45f)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .then(
                                            if (selected) {
                                                Modifier.border(2.dp, colors.accent, RoundedCornerShape(10.dp))
                                            } else {
                                                Modifier.border(0.5.dp, colors.line, RoundedCornerShape(10.dp))
                                            },
                                        )
                                        .padding(3.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(fill)),
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "色相",
                    color = colors.inkSecondary,
                    fontSize = 12.5.sp,
                )
                Slider(
                    value = hue,
                    onValueChange = {
                        pickedSwatch = null
                        hue = it
                    },
                    valueRange = 0f..360f,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.accent,
                        activeTrackColor = colors.accent,
                        inactiveTrackColor = colors.line,
                    ),
                )
                Text(
                    text = "柔和透明度 ${(alpha * 100).roundToInt()}%",
                    color = colors.inkSecondary,
                    fontSize = 12.5.sp,
                )
                Slider(
                    value = alpha,
                    onValueChange = {
                        pickedSwatch = null
                        alpha = it.coerceIn(0.15f, 0.45f)
                    },
                    valueRange = 0.15f..0.45f,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.accent,
                        activeTrackColor = colors.accent,
                        inactiveTrackColor = colors.line,
                    ),
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.bg,
                border = BorderStroke(0.5.dp, colors.line),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "纸墨留痕，字字生香",
                        color = colors.ink,
                        fontSize = 15.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(previewArgb))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }

            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onApply(previewArgb)
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (colors.useTonalPrimary) colors.accentSoft else colors.accent,
                    contentColor = if (colors.useTonalPrimary) colors.accent else colors.inkOnSolid,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text("确定应用", fontSize = 14.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkHighlightNoteSheet(
    highlight: BookHighlight,
    onDismiss: () -> Unit,
    onSave: (BookHighlight, HighlightStyle) -> Unit,
    onDelete: (BookHighlight) -> Unit,
) {
    val colors = InkTheme.colors
    val haptic = LocalHapticFeedback.current
    var note by remember(highlight.time, highlight.note) { mutableStateOf(highlight.note) }
    var selectedFill by remember(highlight.time, highlight.style) {
        mutableIntStateOf(
            highlight.styleObj().fill.takeIf { it != 0 } ?: INK_DEFAULT_HIGHLIGHT_FILL,
        )
    }
    var showColorPicker by remember(highlight.time) { mutableStateOf(false) }
    val selectedStyle = inkHighlightStyle(selectedFill)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (highlight.note.isBlank()) "写笔记" else "编辑笔记",
                        color = colors.ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = highlight.chapterName,
                        color = colors.inkSecondary,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "关闭",
                        tint = colors.ink,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceSubtle,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(vertical = 12.dp),
                ) {
                    Spacer(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(inkOpaqueColor(selectedFill)),
                    )
                    Text(
                        text = highlight.bookText,
                        color = colors.ink,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp, end = 16.dp),
                    )
                }
            }

            InkHighlightPresetColorRow(
                selectedFill = selectedFill,
                isNight = colors.isDark,
                onSelect = { selectedFill = it },
                onOpenPicker = { showColorPicker = true },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("想法与笔记") },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.line,
                    focusedLabelColor = colors.accent,
                    unfocusedLabelColor = colors.inkSecondary,
                    cursorColor = colors.accent,
                    focusedTextColor = colors.ink,
                    unfocusedTextColor = colors.ink,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDelete(highlight)
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkSecondary),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("删除划线", fontSize = 14.sp)
                }
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSave(
                            highlight.copy(note = note.trim()).apply { applyStyle(selectedStyle) },
                            selectedStyle,
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (colors.useTonalPrimary) colors.accentSoft else colors.accent,
                        contentColor = if (colors.useTonalPrimary) colors.accent else colors.inkOnSolid,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("保存笔记", fontSize = 14.sp)
                }
            }
        }
    }

    if (showColorPicker) {
        InkHighlightColorPickerSheet(
            initialColor = selectedFill,
            onDismiss = { showColorPicker = false },
            onApply = { fill ->
                selectedFill = fill
                showColorPicker = false
            },
        )
    }
}
