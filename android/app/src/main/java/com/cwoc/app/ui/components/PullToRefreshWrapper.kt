package com.cwoc.app.ui.components
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.cwoc.app.data.repository.SyncRepository
import com.cwoc.app.data.sync.SyncEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * Gives composables access to the shared pull-to-refresh sync
 * (push dirty records, then pull server changes).
 */
@HiltViewModel
class PullRefreshViewModel @Inject constructor(
    private val syncRepository: SyncRepository,
    private val syncEngine: SyncEngine
) : ViewModel() {
    suspend fun pushAndPull() {
        val hwmBefore = syncRepository.getHighWaterMark()
        syncEngine.reportLog("[PTR] pull-to-refresh start: highWaterMark=$hwmBefore")
        val result = syncRepository.pushAndPull()
        val hwmAfter = syncRepository.getHighWaterMark()
        val level = if (result is com.cwoc.app.data.repository.SyncResult.Success) "info" else "error"
        syncEngine.reportLog("[PTR] pull-to-refresh done: result=$result highWaterMark $hwmBefore -> $hwmAfter", level)
    }

    suspend fun log(message: String, level: String = "info") {
        syncEngine.reportLog(message, level)
    }
}

/**
 * The single pull-to-refresh wrapper used by every view and the chit editor.
 *
 * On pull-down it runs the standard sync (push dirty records, pull all server
 * changes: chits, contacts, settings, tag renames), then [onRefresh] for any
 * screen-specific extras (e.g. weather or badge fetches).
 *
 * @param onRefresh Optional screen-specific refresh that runs after the sync
 * @param modifier Modifier for the container
 * @param content The scrollable content to wrap
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRefreshListScreen(
    modifier: Modifier = Modifier,
    onRefresh: suspend () -> Unit = {},
    content: @Composable () -> Unit
) {
    val refreshViewModel: PullRefreshViewModel = hiltViewModel()
    val state = rememberPullToRefreshState()
    if (state.isRefreshing) {
        LaunchedEffect(true) {
            try {
                refreshViewModel.pushAndPull()
                onRefresh()
            } catch (e: Exception) {
                android.util.Log.e("CWOC_PTR", "Pull-to-refresh failed: ${e.message}", e)
                refreshViewModel.log("[PTR] pull-to-refresh FAILED: ${e.javaClass.simpleName}: ${e.message}\n${e.stackTraceToString().take(1500)}", "error")
            } finally {
                state.endRefresh()
            }
        }
    }
    // clipToBounds: at rest the indicator sits just above the box; without
    // clipping it (and its shadow) draws over whatever is above, looking stuck.
    Box(
        modifier = modifier
            .clipToBounds()
            .nestedScroll(state.nestedScrollConnection)
    ) {
        content()
        PullToRefreshContainer(
            state = state,
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
}
