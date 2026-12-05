package io.legado.app.inkpaper.ui.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.RssSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn

class InkDiscoverViewModel : ViewModel() {

    val exploreSources: StateFlow<List<BookSourcePart>?> = appDb.bookSourceDao.flowExplore()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val rssSources: StateFlow<List<RssSource>?> = appDb.rssSourceDao.flowEnabled()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    fun selectTab(index: Int) {
        _selectedTab.value = index
    }
}
