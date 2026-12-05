package io.legado.app.inkpaper.navigation

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook as MenuBookFilled
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Explore as ExploreFilled
import androidx.compose.material.icons.filled.GraphicEq as GraphicEqFilled
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.legado.app.R
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.ui.bookdetail.InkBookDetailScreen
import io.legado.app.inkpaper.ui.bookshelf.InkBookshelfScreen
import io.legado.app.inkpaper.ui.discover.InkDiscoverScreen
import io.legado.app.inkpaper.ui.discover.InkExploreBooksScreen
import io.legado.app.inkpaper.ui.me.InkAdvancedToolsScreen
import io.legado.app.inkpaper.ui.me.InkAllBookmarksScreen
import io.legado.app.inkpaper.ui.me.InkMeScreen
import io.legado.app.inkpaper.ui.me.InkReadRecordsScreen
import io.legado.app.inkpaper.ui.search.InkSearchScreen
import io.legado.app.inkpaper.ui.settings.InkBackupScreen
import io.legado.app.inkpaper.ui.settings.InkReadHabitsScreen
import io.legado.app.inkpaper.ui.settings.InkReplaceRulesScreen
import io.legado.app.inkpaper.ui.sources.InkBookSourcesScreen
import io.legado.app.inkpaper.ui.studio.InkAudioStudioScreen
import io.legado.app.utils.toastOnUi

private object InkRoute {
    const val BOOKSHELF = "bookshelf"
    const val DISCOVER = "discover"
    const val AUDIO_STUDIO = "audio_studio"
    const val ME = "me"
    const val SEARCH = "search?q={q}"
    const val BOOK_DETAIL = "book_detail/{bookKey}"
    const val EXPLORE = "explore/{sourceKey}"
    const val BOOK_SOURCES = "book_sources"
    const val REPLACE_RULES = "replace_rules"
    const val BACKUP = "backup"
    const val READ_HABITS = "read_habits"
    const val READ_RECORDS = "read_records"
    const val ALL_BOOKMARKS = "all_bookmarks"
    const val ADVANCED_TOOLS = "advanced_tools"

    fun search(query: String? = null): String =
        if (query.isNullOrBlank()) "search" else "search?q=${InkNavCache.encodeKey(query)}"
    fun bookDetail(bookUrl: String): String = "book_detail/${InkNavCache.encodeKey(bookUrl)}"
    fun explore(sourceUrl: String): String = "explore/${InkNavCache.encodeKey(sourceUrl)}"
}

private val mainTabRoutes = setOf(
    InkRoute.BOOKSHELF,
    InkRoute.DISCOVER,
    InkRoute.AUDIO_STUDIO,
    InkRoute.ME,
)

private const val NAV_THROTTLE_WINDOW_MS = 350L

/**
 * Drops repeated navigation to the same route within [NAV_THROTTLE_WINDOW_MS],
 * preventing rapid taps from pushing duplicate destinations.
 */
private class InkNavThrottle {
    private var lastRoute: String? = null
    private var lastTimeMs: Long = 0L

    fun shouldNavigate(route: String, nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        if (route == lastRoute && nowMs - lastTimeMs < NAV_THROTTLE_WINDOW_MS) {
            return false
        }
        lastRoute = route
        lastTimeMs = nowMs
        return true
    }
}

private data class InkTabItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

private val mainTabs = listOf(
    InkTabItem(
        InkRoute.BOOKSHELF,
        "书架",
        Icons.AutoMirrored.Outlined.MenuBook,
        Icons.AutoMirrored.Filled.MenuBookFilled,
    ),
    InkTabItem(InkRoute.DISCOVER, "发现", Icons.Outlined.Explore, Icons.Filled.ExploreFilled),
    InkTabItem(
        InkRoute.AUDIO_STUDIO,
        "有声书",
        Icons.Outlined.GraphicEq,
        Icons.Filled.GraphicEqFilled,
    ),
    InkTabItem(InkRoute.ME, "我的", Icons.Outlined.PersonOutline, Icons.Filled.Person),
)

@Composable
fun InkAppRoot(
    onExitApp: () -> Unit = {},
) {
    val colors = InkTheme.colors
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val appContext = LocalContext.current
    val navThrottle = remember { InkNavThrottle() }

    fun navigateThrottled(route: String, configure: NavOptionsBuilder.() -> Unit = {}) {
        if (!navThrottle.shouldNavigate(route)) return
        navController.navigate(route) {
            launchSingleTop = true
            configure()
        }
    }

    fun openBookDetail(bookUrl: String) {
        if (bookUrl.isBlank()) {
            appContext.toastOnUi("书籍链接无效")
            return
        }
        navigateThrottled(InkRoute.bookDetail(bookUrl))
    }

    fun openExplore(sourceUrl: String) {
        if (sourceUrl.isBlank()) {
            appContext.toastOnUi("书源链接无效")
            return
        }
        navigateThrottled(InkRoute.explore(sourceUrl))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        NavHost(
            navController = navController,
            startDestination = InkRoute.BOOKSHELF,
            enterTransition = {
                val isTabSwitch = initialState.destination.route in mainTabRoutes &&
                    targetState.destination.route in mainTabRoutes
                if (isTabSwitch) {
                    fadeIn(tween(180))
                } else {
                    slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } +
                        fadeIn(tween(180))
                }
            },
            exitTransition = {
                val isTabSwitch = initialState.destination.route in mainTabRoutes &&
                    targetState.destination.route in mainTabRoutes
                if (isTabSwitch) {
                    fadeOut(tween(180))
                } else {
                    slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it / 4 } +
                        fadeOut(tween(280), targetAlpha = 0.88f)
                }
            },
            popEnterTransition = {
                val isTabSwitch = initialState.destination.route in mainTabRoutes &&
                    targetState.destination.route in mainTabRoutes
                if (isTabSwitch) {
                    fadeIn(tween(180))
                } else {
                    slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it / 4 } +
                        fadeIn(tween(280), initialAlpha = 0.88f)
                }
            },
            popExitTransition = {
                val isTabSwitch = initialState.destination.route in mainTabRoutes &&
                    targetState.destination.route in mainTabRoutes
                if (isTabSwitch) {
                    fadeOut(tween(180))
                } else {
                    slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { it }
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(InkRoute.BOOKSHELF) {
                val context = LocalContext.current
                var exitTime by remember { mutableLongStateOf(0L) }
                BackHandler(enabled = currentRoute == InkRoute.BOOKSHELF) {
                    val now = System.currentTimeMillis()
                    if (now - exitTime > 2000L) {
                        context.toastOnUi(R.string.double_click_exit)
                        exitTime = now
                    } else {
                        onExitApp()
                    }
                }
                InkBookshelfScreen(
                    onOpenSearch = { navigateThrottled(InkRoute.search()) },
                    onOpenDetail = { book ->
                        InkNavCache.putBook(book)
                        openBookDetail(book.bookUrl)
                    },
                    onOpenBookSources = { navigateThrottled(InkRoute.BOOK_SOURCES) },
                    onOpenBackup = { navigateThrottled(InkRoute.BACKUP) },
                )
            }
            composable(InkRoute.DISCOVER) {
                InkDiscoverScreen(
                    onOpenSearch = { navigateThrottled(InkRoute.search()) },
                    onOpenExplore = { sourceUrl ->
                        openExplore(sourceUrl)
                    },
                    onOpenBookSources = { navigateThrottled(InkRoute.BOOK_SOURCES) },
                )
            }
            composable(InkRoute.AUDIO_STUDIO) {
                InkAudioStudioScreen()
            }
            composable(InkRoute.ME) {
                InkMeScreen(
                    onOpenReadHabits = { navigateThrottled(InkRoute.READ_HABITS) },
                    onOpenBookSources = { navigateThrottled(InkRoute.BOOK_SOURCES) },
                    onOpenReplaceRules = { navigateThrottled(InkRoute.REPLACE_RULES) },
                    onOpenBackup = { navigateThrottled(InkRoute.BACKUP) },
                    onOpenReadRecords = { navigateThrottled(InkRoute.READ_RECORDS) },
                    onOpenAllBookmarks = { navigateThrottled(InkRoute.ALL_BOOKMARKS) },
                    onOpenAdvancedTools = { navigateThrottled(InkRoute.ADVANCED_TOOLS) },
                )
            }
            composable(
                route = InkRoute.SEARCH,
                arguments = listOf(
                    navArgument("q") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val rawQuery = entry.arguments?.getString("q").orEmpty()
                val initialQuery = if (rawQuery.isBlank()) "" else InkNavCache.decodeKey(rawQuery)
                InkSearchScreen(
                    onBack = { navController.popBackStack() },
                    onSelectResult = { searchBook ->
                        InkNavCache.putSearchBook(searchBook)
                        openBookDetail(searchBook.bookUrl)
                    },
                    initialQuery = initialQuery,
                    onOpenBookSources = { navigateThrottled(InkRoute.BOOK_SOURCES) },
                    onBookAddedByUrl = { book ->
                        InkNavCache.putBook(book)
                        openBookDetail(book.bookUrl)
                    },
                )
            }
            composable(
                route = InkRoute.BOOK_DETAIL,
                arguments = listOf(navArgument("bookKey") { type = NavType.StringType }),
            ) { entry ->
                val encoded = entry.arguments?.getString("bookKey").orEmpty()
                val bookUrl = InkNavCache.decodeKey(encoded)
                InkBookDetailScreen(
                    bookKey = bookUrl,
                    onBack = { navController.popBackStack() },
                    onSearchAuthor = { author ->
                        navigateThrottled(InkRoute.search(author))
                    },
                )
            }
            composable(
                route = InkRoute.EXPLORE,
                arguments = listOf(navArgument("sourceKey") { type = NavType.StringType }),
            ) { entry ->
                val encoded = entry.arguments?.getString("sourceKey").orEmpty()
                val sourceUrl = InkNavCache.decodeKey(encoded)
                InkExploreBooksScreen(
                    sourceUrl = sourceUrl,
                    onBack = { navController.popBackStack() },
                    onSelectBook = { searchBook ->
                        InkNavCache.putSearchBook(searchBook)
                        openBookDetail(searchBook.bookUrl)
                    },
                )
            }
            composable(InkRoute.BOOK_SOURCES) {
                InkBookSourcesScreen(onBack = { navController.popBackStack() })
            }
            composable(InkRoute.REPLACE_RULES) {
                InkReplaceRulesScreen(onBack = { navController.popBackStack() })
            }
            composable(InkRoute.BACKUP) {
                InkBackupScreen(onBack = { navController.popBackStack() })
            }
            composable(InkRoute.READ_HABITS) {
                InkReadHabitsScreen(onBack = { navController.popBackStack() })
            }
            composable(InkRoute.READ_RECORDS) {
                InkReadRecordsScreen(onBack = { navController.popBackStack() })
            }
            composable(InkRoute.ALL_BOOKMARKS) {
                InkAllBookmarksScreen(onBack = { navController.popBackStack() })
            }
            composable(InkRoute.ADVANCED_TOOLS) {
                InkAdvancedToolsScreen(onBack = { navController.popBackStack() })
            }
        }

        AnimatedVisibility(
            visible = currentRoute in mainTabRoutes,
            enter = slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(200)),
            exit = slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            InkFloatingDock(
                currentRoute = currentRoute,
                onSelectTab = { route ->
                    navigateThrottled(route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
            )
        }
    }
}

@Composable
private fun InkFloatingDock(
    currentRoute: String?,
    onSelectTab: (String) -> Unit,
) {
    val colors = InkTheme.colors
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = RoundedCornerShape(32.dp),
            color = colors.surface.copy(alpha = 0.96f),
            shadowElevation = 10.dp,
            border = BorderStroke(0.5.dp, colors.line),
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                mainTabs.forEach { tab ->
                    val selected = currentRoute == tab.route
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    if (selected) colors.accentSoft else Color.Transparent,
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectTab(tab.route)
                                }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.icon,
                                contentDescription = tab.label,
                                tint = if (selected) colors.accent else colors.inkSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = tab.label,
                                color = if (selected) colors.accent else colors.inkSecondary,
                                fontSize = 11.sp,
                                fontWeight = if (selected) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
