package io.legado.app.inkpaper.design

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition

@Composable
fun InkPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = InkTheme.colors
    val titleFontFamily = if (colors.family == InkThemeFamily.GALLERY) {
        FontFamily.Default
    } else {
        InkTheme.serifFont
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = colors.ink,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = titleFontFamily,
            letterSpacing = 0.2.sp,
            modifier = Modifier.weight(1f),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

@Composable
fun InkSubTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = InkTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    tint = colors.ink,
                )
            }
            Text(
                text = title,
                color = colors.ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.line)
    }
}

@Composable
fun InkFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InkTheme.colors
    val solidSelected = colors.family == InkThemeFamily.STUDY
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            if (solidSelected) colors.accent else colors.accentSoft
        } else {
            colors.chip
        },
        label = "chipBg",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) {
            if (solidSelected) colors.inkOnSolid else colors.accent
        } else {
            colors.inkSecondary
        },
        label = "chipFg",
    )
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(bgColor)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = textColor,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

private val defaultCoverShades = listOf(
    Color(0xFF2F4842) to Color(0xFF1F332E),
    Color(0xFF28384D) to Color(0xFF1B2738),
    Color(0xFF5A3732) to Color(0xFF3E2420),
    Color(0xFF474540) to Color(0xFF2F2D29),
    Color(0xFF3E4A56) to Color(0xFF2B343E),
    Color(0xFF4E625B) to Color(0xFF35453F),
)

private val coverTitleColor = Color(0xFFF2EDE4)

private object CoverMemoryCache {
    private const val MAX_BYTES = 16 * 1024 * 1024

    private val cache = object : LruCache<String, ImageBitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
    }
}

internal fun coverShadeIndex(title: String, shadeCount: Int): Int =
    (title.hashCode() and 0x7fffffff) % shadeCount

@Composable
fun InkBookCover(
    coverUrl: String?,
    title: String,
    author: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 6.dp,
    showDot: Boolean = false,
) {
    val colors = InkTheme.colors
    val serifFont = InkTheme.serifFont
    val context = LocalContext.current
    val trimmedUrl = coverUrl?.trim().orEmpty()
    val cachedBitmap = remember(trimmedUrl) {
        if (trimmedUrl.isEmpty()) null else CoverMemoryCache.get(trimmedUrl)
    }
    var loadedFromNetwork by remember(trimmedUrl) { mutableStateOf(false) }

    val bitmap by produceState<ImageBitmap?>(initialValue = cachedBitmap, trimmedUrl) {
        var disposed = false
        var usingCopiedBitmap = false
        if (trimmedUrl.isEmpty()) {
            value = null
            return@produceState
        }
        val hit = CoverMemoryCache.get(trimmedUrl)
        if (hit != null) {
            value = hit
            return@produceState
        }
        value = null
        val target = object : CustomTarget<Bitmap>() {
            override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                if (disposed) return
                // 拷贝一份脱离 Glide BitmapPool 生命周期的不可变软件位图再缓存，
                // 避免 clear(target) 后池化 Bitmap 被回收复用导致崩溃或串图。
                val safeCopy = runCatching {
                    resource.copy(Bitmap.Config.ARGB_8888, false)
                }.getOrNull()
                if (safeCopy != null) {
                    val image = safeCopy.asImageBitmap()
                    CoverMemoryCache.put(trimmedUrl, image)
                    usingCopiedBitmap = true
                    loadedFromNetwork = true
                    value = image
                } else {
                    // 极端低内存下拷贝失败：仅作当次临时渲染，不写入内存缓存。
                    usingCopiedBitmap = false
                    loadedFromNetwork = true
                    value = resource.asImageBitmap()
                }
            }

            override fun onLoadCleared(placeholder: Drawable?) {
                // 独立副本不随 Glide 的 clear(target) 失效，不能误清。
                if (!usingCopiedBitmap && !disposed) {
                    value = null
                }
            }

            override fun onLoadFailed(errorDrawable: Drawable?) {
                if (CoverMemoryCache.get(trimmedUrl) == null && !disposed) {
                    value = null
                }
            }
        }
        val requestManager = runCatching { Glide.with(context) }.getOrNull() ?: return@produceState
        runCatching {
            requestManager.asBitmap()
                .load(trimmedUrl)
                .override(360, 500)
                .into(target)
        }
        awaitDispose {
            disposed = true
            runCatching { requestManager.clear(target) }
        }
    }

    val loaded = bitmap
    val coverAlpha by animateFloatAsState(
        targetValue = if (loaded != null) 1f else 0f,
        animationSpec = tween(durationMillis = if (loadedFromNetwork) 180 else 0),
        label = "coverFade",
    )

    val shadeIndex = remember(title) {
        coverShadeIndex(title, defaultCoverShades.size)
    }
    val (shadeTop, shadeBottom) = defaultCoverShades[shadeIndex]
    val shape = RoundedCornerShape(cornerRadius)
    val spineBrush = remember {
        Brush.horizontalGradient(
            listOf(
                Color.White.copy(alpha = 0.25f),
                Color.Black.copy(alpha = 0.14f),
                Color.White.copy(alpha = 0.10f),
                Color.Transparent,
            )
        )
    }

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .shadow(elevation = if (colors.isDark) 2.dp else 4.dp, shape = shape)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(shadeTop, shadeBottom)))
                .border(0.5.dp, colors.line, shape),
        ) {
            if (loaded != null) {
                Image(
                    bitmap = loaded,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(coverAlpha),
                )
            } else {
                val verticalTitle = remember(title) {
                    title.take(8).toCharArray().joinToString("\n")
                }
                val verticalAuthor = remember(author) {
                    author.take(6).toCharArray().joinToString("\n")
                }
                Text(
                    text = verticalTitle,
                    color = coverTitleColor,
                    fontFamily = serifFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 9.dp),
                )
                if (verticalAuthor.isNotEmpty()) {
                    Text(
                        text = verticalAuthor,
                        color = coverTitleColor,
                        fontSize = 8.5.sp,
                        lineHeight = 10.sp,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 8.dp, bottom = 8.dp),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(7.dp)
                    .background(spineBrush),
            )
        }
        if (showDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 3.dp, y = (-3).dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(colors.bg)
                    .padding(1.5.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
            )
        }
    }
}

@Composable
fun InkCardGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = InkTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        border = if (colors.family == InkThemeFamily.GALLERY) {
            null
        } else {
            BorderStroke(0.5.dp, colors.line.copy(alpha = 0.7f))
        },
        shadowElevation = colors.cardElevation,
    ) {
        Column(content = content)
    }
}

@Composable
fun InkListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val colors = InkTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (leading != null) {
                leading()
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = colors.ink,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        color = colors.inkSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                trailing()
            }
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.line,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
fun InkSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InkTheme.colors
    val hapticFeedback = LocalHapticFeedback.current
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.accent else colors.chip,
        label = "switchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        label = "switchThumb",
    )
    val thumbColor = if (checked) colors.inkOnSolid else colors.surface

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(26.dp)
                .clip(CircleShape)
                .background(trackColor)
                .border(
                    width = 0.5.dp,
                    color = if (checked) colors.accent else colors.line,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(20.dp)
                    .shadow(1.dp, CircleShape)
                    .clip(CircleShape)
                    .background(thumbColor),
            )
        }
    }
}

@Composable
fun InkSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InkTheme.colors
    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.chip)
            .padding(3.dp),
    ) {
        val count = options.size.coerceAtLeast(1)
        val segmentWidth = maxWidth / count
        val segmentHeight = 32.dp
        val offset by animateDpAsState(
            targetValue = segmentWidth * selectedIndex.coerceIn(0, count - 1),
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "segmentOffset",
        )
        Box(
            modifier = Modifier
                .offset(x = offset)
                .width(segmentWidth)
                .height(segmentHeight)
                .shadow(1.dp, RoundedCornerShape(7.dp))
                .clip(RoundedCornerShape(7.dp))
                .background(colors.surface),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(segmentHeight),
        ) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(7.dp))
                        .clickable { onSelect(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (selected) colors.ink else colors.inkSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun InkEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = InkTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            color = colors.ink,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            color = colors.inkSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Spacer(modifier = Modifier.height(18.dp))
            OutlinedButton(
                onClick = onAction,
                shape = CircleShape,
                border = BorderStroke(1.dp, colors.ink),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 9.dp),
            ) {
                Text(text = actionLabel, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
