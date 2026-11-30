package io.legado.app.inkpaper.ui.sources

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InkBookSourcesCheckContractTest {

    @Test
    fun checkSessionIsAcquiredBeforeStartingCheck() {
        val viewModel = projectFile(VIEW_MODEL_PATH)
        val acquireIndex = viewModel.indexOf("Debug.tryStartCheckSession()")
        val startIndex = viewModel.indexOf("CheckSource.start(")
        assertTrue("should call Debug.tryStartCheckSession()", acquireIndex >= 0)
        assertTrue("should call CheckSource.start(", startIndex >= 0)
        assertTrue(
            "check session must be acquired before CheckSource.start",
            acquireIndex < startIndex,
        )

        val startArguments = viewModel.substringAfter("CheckSource.start(").substringBefore(")")
        assertTrue("CheckSource.start should receive the session id", startArguments.contains("sessionId"))
        assertFalse(
            "CheckSource.start must not use System.currentTimeMillis() as session id",
            startArguments.contains("System.currentTimeMillis()"),
        )
    }

    @Test
    fun runningAndStoppingChecksAreHandled() {
        val viewModel = projectFile(VIEW_MODEL_PATH)
        listOf(
            "Debug.isChecking",
            "CheckSource.resume(",
            "CheckSource.stop(",
            "fun stopChecking(",
            "Debug.currentCheckSession()",
        ).forEach { assertTrue("ViewModel should handle $it", viewModel.contains(it)) }
    }

    @Test
    fun checkEventsAreObservedAndReleased() {
        val viewModel = projectFile(VIEW_MODEL_PATH)
        assertTrue(viewModel.contains("EventBus.CHECK_SOURCE"))
        assertTrue(viewModel.contains("EventBus.CHECK_SOURCE_DONE"))
        assertTrue(
            "observers should be registered with observeForever",
            viewModel.split("observeForever(").size - 1 >= 2,
        )

        val onCleared = viewModel.substringAfter("override fun onCleared()")
            .substringBefore("super.onCleared()")
        assertTrue(onCleared.contains("removeObserver("))
        assertTrue(onCleared.contains("EventBus.CHECK_SOURCE"))
        assertTrue(onCleared.contains("EventBus.CHECK_SOURCE_DONE"))
    }

    @Test
    fun screenWiresCheckingStateAndStopAction() {
        val screen = projectFile(SCREEN_PATH)
        assertTrue(
            "screen should collect isCheckingSources",
            screen.contains("isCheckingSources by viewModel.isCheckingSources.collectAsStateWithLifecycle()"),
        )
        assertTrue("screen should call stopChecking", screen.contains("viewModel.stopChecking("))
        assertTrue(screen.contains("停止校验"))
        assertTrue(screen.contains("停止当前书源校验"))
        assertTrue(screen.contains("BookSourceCheckState.UNCHECKABLE -> \"无法校验\""))
    }

    private fun projectFile(path: String): String {
        var root = File(requireNotNull(System.getProperty("user.dir")))
        repeat(6) {
            val candidate = File(root, path)
            if (candidate.isFile) return candidate.readText()
            root = root.parentFile ?: error("Project root not found for: $path")
        }
        error("Project file not found: $path")
    }

    private companion object {
        const val VIEW_MODEL_PATH =
            "app/src/main/java/io/legado/app/inkpaper/ui/sources/InkBookSourcesViewModel.kt"
        const val SCREEN_PATH =
            "app/src/main/java/io/legado/app/inkpaper/ui/sources/InkBookSourcesScreen.kt"
    }
}
