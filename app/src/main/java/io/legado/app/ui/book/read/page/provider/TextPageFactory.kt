package io.legado.app.ui.book.read.page.provider

import io.legado.app.R
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.api.PageFactory
import io.legado.app.ui.book.read.page.entities.TextPage
import splitties.init.appCtx

class TextPageFactory(
    dataSource: DataSource,
    private val ensureAdjacentChapterAction: (Int) -> Unit = { offset ->
        ReadBook.ensureAdjacentChapterLoaded(offset)
    },
) : PageFactory<TextPage>(dataSource) {

    private var moveToNextChapterAction: (Boolean) -> Unit = { upContent ->
        ReadBook.moveToNextChapter(upContent, false)
    }
    private var setPageIndexAction: (Int) -> Unit = { index ->
        ReadBook.setPageIndex(index)
    }

    internal constructor(
        dataSource: DataSource,
        moveToNextChapterAction: (Boolean) -> Unit,
        setPageIndexAction: (Int) -> Unit,
    ) : this(dataSource) {
        this.moveToNextChapterAction = moveToNextChapterAction
        this.setPageIndexAction = setPageIndexAction
    }

    private val keepSwipeTip by lazy { appCtx.getString(R.string.keep_swipe_tip) }
    var isRefreshingResources = false
    private val message: String?
        get() = if (isRefreshingResources) appCtx.getString(R.string.data_loading) else ReadBook.msg

    override fun hasPrev(): Boolean = with(dataSource) {
        if (isRefreshingResources) return@with false
        return hasPrevChapter() || pageIndex > 0
    }

    override fun hasNext(): Boolean = with(dataSource) {
        if (isRefreshingResources) return@with false
        return hasNextChapter() || (currentChapter != null && currentChapter?.isLastIndex(pageIndex) != true)
    }

    override fun hasNextPlus(): Boolean = with(dataSource) {
        if (isRefreshingResources) return@with false
        return hasNextChapter() || pageIndex < (currentChapter?.pageSize ?: 1) - 2
    }

    fun hasCurrentChapter(): Boolean = dataSource.currentChapter != null

    /**
     * 滚动模式下靠近章节边界时检查邻章是否缺失，缺失则补发加载。
     */
    fun ensureAdjacentLoadedForScroll() {
        if (!dataSource.isScroll) return
        if (dataSource.hasNextChapter() && dataSource.nextChapter == null &&
            (dataSource.currentChapter == null ||
                dataSource.pageIndex >= (dataSource.currentChapter?.pageSize ?: 1) - 2)
        ) {
            ensureAdjacentChapterAction(1)
        }
        if (dataSource.hasPrevChapter() && dataSource.prevChapter == null &&
            dataSource.pageIndex <= 1
        ) {
            ensureAdjacentChapterAction(-1)
        }
    }

    override fun moveToFirst() {
        ReadBook.setPageIndex(0)
    }

    override fun moveToLast() = with(dataSource) {
        currentChapter?.let {
            if (it.pageSize == 0) {
                ReadBook.setPageIndex(0)
            } else {
                ReadBook.setPageIndex(it.pageSize.minus(1))
            }
        } ?: ReadBook.setPageIndex(0)
    }

    override fun moveToNext(upContent: Boolean): Boolean = with(dataSource) {
        if (!allowPageMove) return@with false
        return if (hasNext()) {
            val pageIndex = pageIndex
            if (currentChapter == null || currentChapter?.isLastIndex(pageIndex) == true) {
                if (currentChapter == null && nextChapter == null) {
                    return@with false
                }
                moveToNextChapterAction(upContent)
            } else {
                if (pageIndex < 0 || currentChapter?.isLastIndexCurrent(pageIndex) == true) {
                    return@with false
                }
                setPageIndexAction(pageIndex.plus(1))
            }
            if (upContent) upContent(resetPageOffset = false)
            true
        } else
            false
    }

    override fun moveToPrev(upContent: Boolean): Boolean = with(dataSource) {
        if (!allowPageMove) return@with false
        return if (hasPrev()) {
            if (pageIndex <= 0) {
                if (currentChapter == null && prevChapter == null) {
                    return@with false
                }
                if (prevChapter != null && prevChapter?.isCompleted == false) {
                    return@with false
                }
                ReadBook.moveToPrevChapter(upContent, upContentInPlace = false)
            } else {
                if (currentChapter == null) {
                    return@with false
                }
                ReadBook.setPageIndex(pageIndex.minus(1))
            }
            if (upContent) upContent(resetPageOffset = false)
            true
        } else
            false
    }

    override val curPage: TextPage
        get() = with(dataSource) {
            message?.let {
                return@with TextPage(text = it).format()
            }
            currentChapter?.let {
                return@with it.getPage(pageIndex)
                    ?: TextPage(title = it.title).apply { textChapter = it }.format()
            }
            return TextPage().format()
        }

    override val nextPage: TextPage
        get() = with(dataSource) {
            message?.let {
                return@with TextPage(text = it).format()
            }
            currentChapter?.let {
                val pageIndex = pageIndex
                if (pageIndex < it.pageSize - 1) {
                    return@with it.getPage(pageIndex + 1)?.removePageAloudSpan()
                        ?: TextPage(title = it.title).format()
                }
                if (!it.isCompleted) {
                    return@with TextPage(title = it.title).format()
                }
            }
            nextChapter?.let {
                return@with it.getPage(0)?.removePageAloudSpan()
                    ?: TextPage(title = it.title).format()
            }
            return TextPage().format()
        }

    override val prevPage: TextPage
        get() = with(dataSource) {
            message?.let {
                return@with TextPage(text = it).format()
            }
            currentChapter?.let {
                val pageIndex = pageIndex
                if (pageIndex > 0) {
                    return@with it.getPage(pageIndex - 1)?.removePageAloudSpan()
                        ?: TextPage(title = it.title).format()
                }
                if (!it.isCompleted) {
                    return@with TextPage(title = it.title).format()
                }
            }
            prevChapter?.let {
                return@with it.lastPage?.removePageAloudSpan()
                    ?: TextPage(title = it.title).format()
            }
            return TextPage().format()
        }

    override val nextPlusPage: TextPage
        get() = with(dataSource) {
            message?.let {
                return@with TextPage(text = it).format()
            }
            currentChapter?.let {
                val pageIndex = pageIndex
                if (pageIndex < it.pageSize - 2) {
                    return@with it.getPage(pageIndex + 2)?.removePageAloudSpan()
                        ?: TextPage(title = it.title).format()
                }
                if (!it.isCompleted) {
                    return@with TextPage(title = it.title).format()
                }
                nextChapter?.let { nc ->
                    if (pageIndex < it.pageSize - 1) {
                        return@with nc.getPage(0)?.removePageAloudSpan()
                            ?: TextPage(title = nc.title).format()
                    }
                    return@with nc.getPage(1)?.removePageAloudSpan()
                        ?: TextPage(text = keepSwipeTip).format()
                }
            }
            return TextPage().format()
        }
}
