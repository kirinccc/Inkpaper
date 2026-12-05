package io.legado.app.inkpaper.ui.me

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.appDb
import io.legado.app.inkpaper.util.inkExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

class InkMeViewModel : ViewModel() {

    val shelfBookCount: StateFlow<Int?> = appDb.bookDao.flowShelfBookCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val enabledSourceCount: StateFlow<Int?> = appDb.bookSourceDao.flowEnabled()
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _totalReadHours = MutableStateFlow("0")
    val totalReadHours: StateFlow<String> = _totalReadHours.asStateFlow()

    init {
        refreshReadTime()
    }

    fun refreshReadTime() {
        viewModelScope.launch(Dispatchers.IO + inkExceptionHandler("InkMe")) {
            val totalMillis = runCatching { appDb.readRecordDao.allTime }.getOrNull()
                ?: runCatching {
                    appDb.readRecordDao.all.sumOf { it.readTime }
                }.getOrNull()
                ?: return@launch
            val hours = totalMillis / 3_600_000.0
            _totalReadHours.value = if (hours >= 10) {
                hours.toInt().toString()
            } else {
                String.format(Locale.getDefault(), "%.1f", hours)
            }
        }
    }
}
