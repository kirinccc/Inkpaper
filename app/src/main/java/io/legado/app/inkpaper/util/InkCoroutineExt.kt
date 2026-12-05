package io.legado.app.inkpaper.util

import io.legado.app.constant.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler

fun inkExceptionHandler(
    tag: String,
    onError: ((Throwable) -> Unit)? = null,
): CoroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
    if (throwable is CancellationException) return@CoroutineExceptionHandler
    AppLog.put("$tag 发生异常: ${throwable.localizedMessage ?: throwable.javaClass.simpleName}", throwable)
    onError?.invoke(throwable)
}
