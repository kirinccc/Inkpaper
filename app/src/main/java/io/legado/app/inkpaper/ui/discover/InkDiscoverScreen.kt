package io.legado.app.inkpaper.ui.discover

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.inkpaper.design.InkEmptyState
import io.legado.app.inkpaper.design.InkListRow
import io.legado.app.inkpaper.design.InkPageHeader
import io.legado.app.inkpaper.design.InkSegmentedControl
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.design.InkThemeFamily
import io.legado.app.ui.rss.article.RssSortActivity
import io.legado.app.ui.rss.read.ReadRssActivity
import io.legado.app.ui.rss.source.manage.RssSourceActivity

private val GroupCornerRadius = 16.dp
private val ItemSpacing = 14.dp

@Composable
fun InkDiscoverScreen(
    onOpenSearch: () -> Unit,
    onOpenExplore: (String) -> Unit,
    onOpenBookSources: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: InkDiscoverViewModel = viewModel(),
) {
    val colors = InkTheme.colors
    val context = LocalContext.current
    val exploreSources by viewModel.exploreSources.collectAsStateWithLifecycle()
    val rssSources by viewModel.rssSources.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        InkPageHeader(title = "发现")

        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                bottom = 100.dp + WindowInsets.navigationBars.asPaddingValues()
                    .calculateBottomPadding(),
            ),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.chip)
                        .clickable(onClick = onOpenSearch)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "搜索书籍、作者、书源",
                        color = colors.inkSecondary,
                        fontSize = 14.sp,
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(ItemSpacing)) }

            item {
                InkSegmentedControl(
                    options = listOf("书源发现", "RSS 订阅"),
                    selectedIndex = selectedTab,
                    onSelect = { viewModel.selectTab(it) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item { Spacer(modifier = Modifier.height(ItemSpacing)) }

            if (selectedTab == 0) {
                item {
                    DiscoverSectionHeader(
                        title = "可用发现 (${exploreSources?.size ?: 0})",
                        onManage = onOpenBookSources,
                    )
                }
                item { Spacer(modifier = Modifier.height(ItemSpacing)) }

                val sources = exploreSources
                when {
                    sources == null -> Unit
                    sources.isEmpty() -> item {
                        InkEmptyState(
                            title = "暂无可发现书源",
                            subtitle = "请在书源管理中导入或启用支持发现的书源",
                            actionLabel = "前往书源管理",
                            onAction = onOpenBookSources,
                        )
                    }

                    else -> {
                        itemsIndexed(
                            items = sources,
                            key = { _, source -> source.bookSourceUrl },
                        ) { index, source ->
                            InkLazyCardItem(index = index, lastIndex = sources.lastIndex) {
                                InkListRow(
                                    title = source.bookSourceName,
                                    subtitle = source.bookSourceGroup?.takeIf { it.isNotBlank() },
                                    leading = {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(colors.chip),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Explore,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    },
                                    trailing = {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.inkSecondary,
                                        )
                                    },
                                    showDivider = index < sources.lastIndex,
                                    onClick = { onOpenExplore(source.bookSourceUrl) },
                                )
                            }
                        }
                        item { Spacer(modifier = Modifier.height(8.dp)) }
                    }
                }
            } else {
                item {
                    DiscoverSectionHeader(
                        title = "已启用订阅 (${rssSources?.size ?: 0})",
                        onManage = {
                            context.startActivity(Intent(context, RssSourceActivity::class.java))
                        },
                    )
                }
                item { Spacer(modifier = Modifier.height(ItemSpacing)) }

                val sources = rssSources
                when {
                    sources == null -> Unit
                    sources.isEmpty() -> item {
                        InkEmptyState(
                            title = "暂无启用的订阅源",
                            subtitle = "点击右上角管理导入或启用 RSS 订阅源",
                            actionLabel = "前往订阅管理",
                            onAction = {
                                context.startActivity(Intent(context, RssSourceActivity::class.java))
                            },
                        )
                    }

                    else -> {
                        itemsIndexed(
                            items = sources,
                            key = { _, source -> source.sourceUrl },
                        ) { index, source ->
                            InkLazyCardItem(index = index, lastIndex = sources.lastIndex) {
                                InkListRow(
                                    title = source.sourceName,
                                    subtitle = source.sourceGroup?.takeIf { it.isNotBlank() },
                                    leading = {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(colors.chip),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.RssFeed,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    },
                                    trailing = {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.inkSecondary,
                                        )
                                    },
                                    showDivider = index < sources.lastIndex,
                                    onClick = {
                                        if (source.singleUrl) {
                                            ReadRssActivity.start(
                                                context,
                                                true,
                                                source.sourceUrl,
                                                source.sourceName,
                                                source.sourceUrl,
                                            )
                                        } else {
                                            context.startActivity(
                                                Intent(context, RssSortActivity::class.java).apply {
                                                    putExtra("sourceUrl", source.sourceUrl)
                                                },
                                            )
                                        }
                                    },
                                )
                            }
                        }
                        item { Spacer(modifier = Modifier.height(8.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverSectionHeader(
    title: String,
    onManage: () -> Unit,
) {
    val colors = InkTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = colors.ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "管理 ›",
            color = colors.inkSecondary,
            fontSize = 12.5.sp,
            modifier = Modifier.clickable(onClick = onManage),
        )
    }
}

@Composable
private fun InkLazyCardItem(
    index: Int,
    lastIndex: Int,
    content: @Composable () -> Unit,
) {
    val colors = InkTheme.colors
    val shape = RoundedCornerShape(
        topStart = if (index == 0) GroupCornerRadius else 0.dp,
        topEnd = if (index == 0) GroupCornerRadius else 0.dp,
        bottomStart = if (index == lastIndex) GroupCornerRadius else 0.dp,
        bottomEnd = if (index == lastIndex) GroupCornerRadius else 0.dp,
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surface,
        border = if (colors.family == InkThemeFamily.GALLERY) {
            null
        } else {
            BorderStroke(0.5.dp, colors.line.copy(alpha = 0.7f))
        },
        shadowElevation = if (index == 0) colors.cardElevation else 0.dp,
        content = content,
    )
}
