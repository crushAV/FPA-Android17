package `fun`.fpa.ui.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.ui.data.AppRepository
import `fun`.fpa.ui.model.AppListResult
import `fun`.fpa.ui.model.HomeUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 首页 ViewModel：持有扫描状态与搜索词，界面只做渲染。
 *
 * 扫描中重复调用 [refresh] 会被合并，避免下拉/返回前台时并发扫多遍。
 */
class AppListViewModel(
    private val repository: AppRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    /** 重新扫描已 Patch 应用；成功后保留当前搜索词。 */
    fun refresh() {
        // 首次进入时 init 与 onResume 都会触发刷新，这里按 loading 直接合并，
        // 否则会同时跑两次全量扫描（IO 翻倍、列表来回闪）。
        if (_state.value.loading) {
            return
        }
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val result = repository.loadPatchedApps()
            _state.update { current ->
                when (result) {
                    is AppListResult.Success -> current.copy(
                        loading = false,
                        apps = result.apps,
                        error = null,
                        shizukuEnabled = ShizukuHelper.isEnabled(),
                        shizukuGranted = ShizukuHelper.hasPermission(),
                    )
                    is AppListResult.Failure -> current.copy(
                        loading = false,
                        error = result.message,
                        shizukuEnabled = ShizukuHelper.isEnabled(),
                        shizukuGranted = ShizukuHelper.hasPermission(),
                    )
                }
            }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
    }
}

/** 首页 ViewModel 工厂，从 [AppRepository] 构造实例。 */
class AppListViewModelFactory(
    private val repository: AppRepository,
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(AppListViewModel::class.java)) {
            "未知的 ViewModel：${modelClass.name}"
        }
        return AppListViewModel(repository) as T
    }
}
