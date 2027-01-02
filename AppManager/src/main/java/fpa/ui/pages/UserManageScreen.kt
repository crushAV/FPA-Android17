package fpa.ui.pages

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Bundle
import fpa.ui.FpaActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import fpa.ui.components.SegmentedControl
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import `fun`.fpa.BuildConfig
import `fun`.fpa.FPAApp
import `fun`.fpa.IRemoteService
import `fun`.fpa.R
import `fun`.fpa.RemoteInstallResult
import `fun`.fpa.RemoteUserInfo
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.provider.IAppInfoProvider
import `fun`.fpa.scope.DaemonServiceController
import `fun`.fpa.utils.UserUtils
import `fun`.fpa.utils.async.Async
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.Collator
import java.util.Locale

private const val TAB_MODULES = 0
private const val TAB_PATCHED_APPS = 1

private class ManagedAppItem(
    val icon: ImageBitmap?,
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val installedUsers: List<RemoteUserInfo>,
    val missingUsers: List<RemoteUserInfo>
)

private class PendingApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val icon: ImageBitmap?
)

/** 多用户管理页（原来的 UserManagementActivity）：查看模块 / 已处理 App 在各用户下的安装情况并补装。 */
@Composable
fun UserManageScreen(
    tab: Int,
    onTabChange: (Int) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val spacing = LocalUiSpacing.current

    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<ManagedAppItem>>(emptyList()) }
    var loadedTab by remember { mutableStateOf(-1) }
    var reloadKey by remember { mutableStateOf(0) }
    var installTarget by remember { mutableStateOf<Pair<ManagedAppItem, List<RemoteUserInfo>>?>(null) }
    var resultTitle by remember { mutableStateOf<String?>(null) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    val shownItems = if (loadedTab == tab) items else emptyList()
    val shownLoading = loading || loadedTab != tab
    val shownError = if (loadedTab == tab) errorMessage else null

    LaunchedEffect(tab, reloadKey) {
        if (loadedTab != tab) {
            loadedTab = tab
            items = emptyList()
            errorMessage = null
        }
        loading = true
        errorMessage = null
        try {
            items = withContext(Dispatchers.IO) { loadManagedApps(context, tab) }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            items = emptyList()
            errorMessage = context.getString(R.string.async_error_format, t.message ?: t.toString())
        }
        loading = false
    }

    fun formatUserLabel(user: RemoteUserInfo?): String {
        var name = user?.name
        if (name.isNullOrEmpty()) name = context.getString(R.string.user_manage_user_fallback_name)
        val id = user?.id ?: -1
        return context.getString(R.string.user_manage_user_label_format, name, id)
    }

    fun installToUser(item: ManagedAppItem, user: RemoteUserInfo) {
        Async.runLoading(context) { operator ->
            operator.setText(context.getString(R.string.user_manage_installing_format, formatUserLabel(user)))
            val result: RemoteInstallResult? =
                UserManagementActivity.requireRemoteService(context)
                    .installExistingPackageAsUser(item.packageName, user.id)
            Async.runOnUi {
                val msg = if (result == null) {
                    context.getString(R.string.user_manage_install_result_unknown)
                } else {
                    result.getDisplayMessage()
                }
                resultTitle = context.getString(R.string.user_manage_install_result_title)
                resultMessage = context.getString(
                    R.string.user_manage_install_result_message,
                    item.label,
                    formatUserLabel(user),
                    msg
                )
                if (result != null && result.success) reloadKey++
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FpaPage(
            title = context.getString(R.string.user_manage_title),
            subtitle = context.getString(if (tab == TAB_MODULES) R.string.user_manage_tab_modules else R.string.user_manage_tab_apps),
            onBack = onBack
        ) {
            val listBackdrop = rememberLayerBackdrop()
            var glassReady by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(280)
                glassReady = true
            }
            var barHeightPx by remember { mutableStateOf(0) }
            val barHeight = with(LocalDensity.current) { barHeightPx.toDp() }
            val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (glassReady) Modifier.layerBackdrop(listBackdrop) else Modifier)
                ) {
                    val error = shownError
                    if (error != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = barHeight + 12.dp)
                                .padding(horizontal = spacing.horizontal)
                                .padding(bottom = bottomInset + 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = error,
                                style = MiuixTheme.textStyles.body2,
                                color = colors.onSurfaceVariantSummary
                            )
                        }
                    } else if (!shownLoading && shownItems.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = barHeight + 12.dp)
                                .padding(horizontal = spacing.horizontal)
                                .padding(bottom = bottomInset + 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = context.getString(
                                    if (tab == TAB_MODULES) R.string.user_manage_empty_modules else R.string.user_manage_empty_apps
                                ),
                                style = MiuixTheme.textStyles.body2,
                                color = colors.onSurfaceVariantSummary
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = spacing.horizontal,
                                end = spacing.horizontal,
                                top = barHeight + 12.dp,
                                bottom = bottomInset + 24.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(spacing.listGap)
                        ) {
                            if (shownLoading) {
                                item(key = "user_manage_loading") {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                    )
                                }
                            }
                            items(items = shownItems, key = { it.packageName }) { item ->
                                UserManageCard(
                                    item = item,
                                    formatUser = { formatUserLabel(it) },
                                    onClick = {
                                        if (item.missingUsers.isNotEmpty()) {
                                            installTarget = item to item.missingUsers
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                // 固定悬浮液态玻璃胶囊：模块 / App 切换
                FpaFloatingGlassBar(
                    backdrop = listBackdrop,
                    enabled = glassReady,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = spacing.horizontal)
                        .onSizeChanged { barHeightPx = it.height }
                ) {
                    SegmentedControl(
                        options = listOf(
                            context.getString(R.string.user_manage_tab_modules),
                            context.getString(R.string.user_manage_tab_apps)
                        ),
                        selectedIndex = tab,
                        onSelect = { onTabChange(it) }
                    )
                }
            }
        }

        val target = installTarget
        if (target != null) {
            val item = target.first
            val missing = target.second
            FpaActionListDialog(
                title = context.getString(R.string.user_manage_install_dialog_title),
                options = missing.map { formatUserLabel(it) },
                onSelect = { index ->
                    val user = missing.getOrNull(index)
                    if (user != null) installToUser(item, user)
                },
                onDismiss = { installTarget = null }
            )
        }

        val title = resultTitle
        val message = resultMessage
        if (title != null && message != null) {
            FpaMessageDialog(
                title = title,
                message = message,
                confirmText = context.getString(R.string.dialog_ok),
                onConfirm = {
                    resultTitle = null
                    resultMessage = null
                },
                onDismiss = {
                    resultTitle = null
                    resultMessage = null
                }
            )
        }
    }
}

@Composable
private fun UserManageCard(item: ManagedAppItem, formatUser: (RemoteUserInfo?) -> String, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top
        ) {
            val icon = item.icon
            if (icon != null) {
                androidx.compose.foundation.Image(
                    bitmap = icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                Box(modifier = Modifier.size(42.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.label,
                    style = MiuixTheme.textStyles.subtitle,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = context.getString(
                        R.string.user_manage_version_format,
                        if (item.versionName.isEmpty()) "-" else item.versionName,
                        item.versionCode.toString()
                    ),
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.packageName,
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.installedUsers.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = item.installedUsers.joinToString("  ") { formatUser(it) },
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurface
                    )
                }
                if (item.missingUsers.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = context.getString(
                            R.string.user_manage_install_hint,
                            item.missingUsers.size.toString()
                        ),
                        style = MiuixTheme.textStyles.footnote2,
                        color = accent
                    )
                }
            }
        }
    }
}

/** 多用户列表图标按“包名#版本号”缓存，切换页签/重载时避免重复加载和生成 Bitmap。 */
private val userManageIconCache = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()

private fun loadManagedApps(context: Context, itemType: Int): List<ManagedAppItem> {
    val remote = UserManagementActivity.requireRemoteService(context)
    val rawUsers = remote.getUsers() ?: emptyList()
    val users = rawUsers.sortedBy { it.id }

    val pm = context.packageManager
    val packages = pm.getInstalledPackages(PackageManager.GET_META_DATA)
    val map = LinkedHashMap<String, PendingApp>()
    for (pkg in packages) {
        val appInfo = buildAppInfo(pm, pkg) ?: continue
        val include = if (itemType == TAB_MODULES) {
            pkg.packageName == BuildConfig.APPLICATION_ID || AppHelper.checkIsXposedModule(appInfo) != null
        } else {
            AppHelper.checkApkIsPatched(appInfo.apkPath) != null
        }
        if (!include) continue
        if (!map.containsKey(pkg.packageName)) {
            val applicationInfo = pkg.applicationInfo ?: continue
            val iconKey = "${pkg.packageName}#${pkg.longVersionCode}"
            val icon = userManageIconCache[iconKey] ?: drawableToImageBitmap(applicationInfo.loadIcon(pm))
                .also { if (it != null) userManageIconCache[iconKey] = it }
            map[pkg.packageName] = PendingApp(
                packageName = pkg.packageName,
                label = appInfo.name ?: pkg.packageName,
                versionName = pkg.versionName ?: "",
                versionCode = pkg.longVersionCode,
                icon = icon
            )
        }
    }

    val collator = Collator.getInstance(Locale.getDefault())
    val sorted = map.values.sortedWith(
        Comparator<PendingApp> { left, right ->
            var cmp = 0
            if (itemType == TAB_MODULES) {
                val leftIsFpa = left.packageName == BuildConfig.APPLICATION_ID
                val rightIsFpa = right.packageName == BuildConfig.APPLICATION_ID
                if (leftIsFpa != rightIsFpa) cmp = if (leftIsFpa) -1 else 1
            }
            if (cmp == 0) cmp = collator.compare(left.label, right.label)
            cmp
        }
    )

    val result = ArrayList<ManagedAppItem>()
    for (app in sorted) {
        val installedIds = try {
            remote.getPackageInstalledUsers(app.packageName)
        } catch (t: Throwable) {
            null
        }
        val installed = ArrayList<RemoteUserInfo>()
        val missing = ArrayList<RemoteUserInfo>()
        val installedSet = if (installedIds == null) emptySet() else installedIds.toSet()
        for (user in users) {
            if (installedSet.contains(user.id)) installed.add(user) else missing.add(user)
        }
        result.add(
            ManagedAppItem(
                icon = app.icon,
                label = app.label,
                packageName = app.packageName,
                versionName = app.versionName,
                versionCode = app.versionCode,
                installedUsers = installed,
                missingUsers = missing
            )
        )
    }
    return result
}

private fun buildAppInfo(pm: PackageManager, packageInfo: PackageInfo): IAppInfoProvider.AppInfo? {
    val applicationInfo = packageInfo.applicationInfo ?: return null
    val appInfo = IAppInfoProvider.AppInfo()
    appInfo.packageName = packageInfo.packageName
    appInfo.name = applicationInfo.loadLabel(pm).toString()
    appInfo.versionName = packageInfo.versionName
    appInfo.versionCode = packageInfo.longVersionCode
    appInfo.apkPath = applicationInfo.sourceDir
    val desc = applicationInfo.loadDescription(pm)
    if (desc != null) appInfo.desc = desc.toString()
    val splits = applicationInfo.splitPublicSourceDirs
    if (splits != null) appInfo.splitPath = ArrayList(splits.toList())
    return appInfo
}

/** 多用户管理页宿主 Activity。 */
class UserManagementActivity : FpaActivity() {
    private var currentTab by mutableStateOf(TAB_MODULES)
    private var firstResume = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState != null) {
            currentTab = savedInstanceState.getInt(STATE_SELECTED_TAB, TAB_MODULES)
        }
        if (!canUseFeature()) {
            FPAApp.toast(getString(R.string.user_manage_unavailable))
            finish()
            return
        }
        setContent {
            FpaPageTheme {
                UserManageScreen(
                    tab = currentTab,
                    onTabChange = { currentTab = it },
                    onBack = { finish() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // onCreate 已做过一次完整校验，首次 onResume 不再重复 binder 探测，避免占用转场首帧。
        if (firstResume) {
            firstResume = false
            return
        }
        if (!canUseFeature()) finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SELECTED_TAB, currentTab)
    }

    companion object {
        private const val STATE_SELECTED_TAB = "selected_tab"

        @JvmStatic
        fun canUseFeature(): Boolean {
            return UserUtils.getSelfUserId() == 0 &&
                ShizukuHelper.isEnabled() &&
                ShizukuHelper.hasPermission() &&
                getRemoteService() != null
        }

        @JvmStatic
        fun getRemoteService(): IRemoteService? {
            var remote = DaemonServiceController.getCachedRemoteService()
            if (remote == null) remote = FPAApp.service
            if (remote == null) return null
            val binder = try {
                remote.asBinder()
            } catch (t: Throwable) {
                null
            }
            if (binder == null || !binder.pingBinder()) return null
            return remote
        }

        @JvmStatic
        fun requireRemoteService(context: Context): IRemoteService {
            return getRemoteService() ?: throw IllegalStateException(context.getString(R.string.user_manage_service_unavailable))
        }
    }
}
