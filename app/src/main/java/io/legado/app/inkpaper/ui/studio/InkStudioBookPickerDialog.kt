package io.legado.app.inkpaper.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.data.entities.Book
import io.legado.app.inkpaper.design.InkBookCover
import io.legado.app.inkpaper.design.InkEmptyState
import io.legado.app.inkpaper.design.InkSubTopBar
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.tts.BreezeChapterPackStore
import io.legado.app.inkpaper.tts.BreezeContentDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun InkStudioBookPickerDialog(
    books: List<Book>,
    selectedBookUrl: String,
    onSelect: (Book) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = InkTheme.colors
    var query by remember { mutableStateOf("") }
    var cachedCountByHash by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }

    LaunchedEffect(books) {
        cachedCountByHash = withContext(Dispatchers.IO) {
            books.associate { book ->
                val bookHash = BreezeContentDigest.bookHash(book.bookUrl)
                bookHash to BreezeChapterPackStore.instance.bookStats(bookHash).chapterCount
            }.filterValues { it > 0 }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = colors.bg) {
            Column(modifier = Modifier.fillMaxSize()) {
                InkSubTopBar(title = "选择书架书籍", onBack = onDismiss)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.chip)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (query.isEmpty()) {
                                Text(
                                    text = "搜索书名或作者",
                                    color = colors.inkSecondary,
                                    fontSize = 13.sp,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = TextStyle(color = colors.ink, fontSize = 13.sp),
                                cursorBrush = SolidColor(colors.ink),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (query.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "清空",
                                tint = colors.inkSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { query = "" },
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.line)

                val filtered = remember(books, query) {
                    if (query.isBlank()) {
                        books
                    } else {
                        books.filter {
                            it.name.contains(query, ignoreCase = true) ||
                                it.author.contains(query, ignoreCase = true)
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    InkEmptyState(
                        title = if (books.isEmpty()) "书架暂无书籍" else "未找到匹配书籍",
                        subtitle = if (books.isEmpty()) "先去书城添加几本书吧" else "换个关键词试试",
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(filtered, key = { it.bookUrl }) { book ->
                            val bookHash = BreezeContentDigest.bookHash(book.bookUrl)
                            val cachedCount = cachedCountByHash[bookHash] ?: 0
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelect(book)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                InkBookCover(
                                    coverUrl = book.getDisplayCover(),
                                    title = book.name,
                                    author = book.author,
                                    modifier = Modifier.size(width = 40.dp, height = 56.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = book.name,
                                        color = colors.ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = book.author,
                                        color = colors.inkSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "读至第 ${book.durChapterIndex + 1} 章" +
                                            if (book.totalChapterNum > 0) {
                                                " / 共 ${book.totalChapterNum} 章"
                                            } else {
                                                ""
                                            },
                                        color = colors.inkTertiary,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (cachedCount > 0) {
                                        Text(
                                            text = "已缓存 $cachedCount 章",
                                            color = colors.inkSecondary,
                                            fontSize = 10.5.sp,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .padding(top = 2.dp)
                                                .clip(CircleShape)
                                                .background(colors.chip)
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                if (book.bookUrl == selectedBookUrl) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "当前书籍",
                                        tint = colors.ink,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.line,
                                modifier = Modifier.padding(start = 20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
