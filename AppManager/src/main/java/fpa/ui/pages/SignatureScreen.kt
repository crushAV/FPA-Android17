package fpa.ui.pages

import android.os.Bundle
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import fpa.ui.FpaActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fpa.ui.anim.FpaMotion
import fpa.ui.anim.fpaPredictiveBackDim
import fpa.ui.anim.fpaPredictiveBackTransform
import fpa.ui.anim.fpaTween
import fpa.ui.anim.rememberPredictiveBackProgress
import fpa.ui.components.SwitchRow
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalAnimationColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.R
import `fun`.fpa.patcher.SignConfig
import `fun`.fpa.provider.SignatureProvider
import `fun`.fpa.utils.ConfigUtils
import `fun`.fpa.utils.SigningUtils
import `fun`.fpa.utils.SystemFileSelector
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_SIGNATURE_FILE_BYTES = 16 * 1024 * 1024

private fun readBytesLimited(input: InputStream, maxBytes: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) throw IOException("Signature file is too large")
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

/** 签名管理页（原来的 SignatureEditDialog）。 */
@Composable
fun SignatureScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val animationColor = LocalAnimationColor.current
    val spacing = LocalUiSpacing.current

    var signatures by remember { mutableStateOf<List<SignConfig>>(emptyList()) }
    var builtinEnabled by remember { mutableStateOf(true) }
    var signaturesLoading by remember { mutableStateOf(true) }
    var form by remember { mutableStateOf<SignatureForm?>(null) }
    var deleteTarget by remember { mutableStateOf<SignConfig?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var formClosing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val formBack = rememberPredictiveBackProgress(
        enabled = form != null && !formClosing,
        onSettle = { formClosing = true },
        onCommit = { progress ->
            progress.animateTo(1f, fpaTween(FpaMotion.SIGNATURE_FORM_CLOSE))
            form = null
            formClosing = false
            progress.snapTo(0f)
        }
    )

    fun reload() {
        scope.launch {
            val (enabled, loaded) = withContext(Dispatchers.IO) {
                SignatureProvider.isBuiltinEnabled() to SignatureProvider.getSignatures()
            }
            builtinEnabled = enabled
            signatures = loaded
            signaturesLoading = false
        }
    }

    LaunchedEffect(Unit) {
        val (enabled, loaded) = withContext(Dispatchers.IO) {
            SignatureProvider.isBuiltinEnabled() to SignatureProvider.getSignatures()
        }
        builtinEnabled = enabled
        signatures = loaded
        signaturesLoading = false
    }

    fun loadAliases(editing: SignatureForm) {
        val storeKey = editing.key.trim()
        if (storeKey.isEmpty()) {
            editing.aliases = emptyList()
            editing.aliasesError = context.getString(R.string.signature_error_store_key_empty)
            return
        }
        editing.loadingAliases = true
        editing.aliasesError = null
        val requestId = editing.aliasRequestId + 1
        editing.aliasRequestId = requestId
        val requestKey = storeKey
        scope.launch {
            val aliasesResult: List<String>? = withContext(Dispatchers.IO) {
                try {
                    if (editing.existing != null) {
                        SigningUtils.listAliases(editing.existing.path, requestKey)
                    } else {
                        SigningUtils.listAliases(editing.jksBytes ?: ByteArray(0), requestKey)
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    null
                }
            }
            // 只接受最新一次请求的结果，避免旧密码的结果覆盖新状态。
            if (editing.aliasRequestId != requestId) return@launch
            editing.loadingAliases = false
            if (aliasesResult == null) {
                editing.aliases = emptyList()
                editing.aliasesError = context.getString(R.string.signature_error_store_invalid)
            } else {
                editing.aliases = aliasesResult
                editing.aliasesLoaded = true
                editing.aliasesError = if (aliasesResult.isEmpty()) {
                    context.getString(R.string.signature_aliases_empty)
                } else {
                    null
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .preferredFrameRate(FrameRateCategory.High)
    ) {
        FpaPage(
            title = stringResource(R.string.signature_manage_title),
            subtitle = stringResource(R.string.signature_manage_subtitle),
            onBack = onBack
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.horizontal)
            ) {
                Button(
                    onClick = {
                        SystemFileSelector.selectFiles(
                            context.getString(R.string.signature_select_file_title),
                            "*/*"
                        ) { file ->
                            scope.launch {
                                try {
                                    val bytes = withContext(Dispatchers.IO) {
                                        val input = context.contentResolver.openInputStream(file.uri)
                                            ?: throw IllegalStateException(
                                                context.getString(R.string.common_file_open_failed)
                                            )
                                        input.use { readBytesLimited(it, MAX_SIGNATURE_FILE_BYTES) }
                                    }
                                    form = SignatureForm(existing = null, jksBytes = bytes)
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (t: Throwable) {
                                    notice = context.getString(
                                        R.string.signature_save_failed_format,
                                        t.message ?: t.toString()
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = stringResource(R.string.signature_add), style = MiuixTheme.textStyles.button)
                }
                Spacer(Modifier.height(spacing.listGap))
                if (signaturesLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        signatures.forEachIndexed { index, sign ->
                            val builtin = SignatureProvider.isBuiltin(sign.p_custom_id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !builtin) {
                                        form = SignatureForm(existing = sign, jksBytes = null)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painter = painterResource(
                                        if (builtin) R.drawable.ic_shield else R.drawable.icon_signature
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(end = 12.dp)
                                        .size(24.dp),
                                    tint = if (builtin) accent else colors.onSurfaceVariantSummary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = sign.name ?: "",
                                        style = MiuixTheme.textStyles.subtitle,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = if (builtin) {
                                            context.getString(
                                                R.string.signature_item_builtin_alias_format,
                                                sign.alias ?: ""
                                            )
                                        } else {
                                            context.getString(
                                                R.string.signature_item_custom_alias_format,
                                                sign.alias ?: ""
                                            )
                                        },
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = colors.onSurfaceVariantSummary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!builtin) {
                                    Icon(
                                        painter = painterResource(R.drawable.icon_chevron_right),
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = colors.onSurfaceVariantSummary
                                    )
                                }
                            }
                            if (index != signatures.lastIndex) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .height(1.dp)
                                        .background(colors.onSurfaceVariantSummary.copy(alpha = 0.12f))
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(spacing.listGap))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        SwitchRow(
                            title = stringResource(R.string.signature_builtin_toggle_title),
                            summary = stringResource(
                                if (builtinEnabled) R.string.signature_builtin_toggle_summary_on
                                else R.string.signature_builtin_toggle_summary_off
                            ),
                            checked = builtinEnabled,
                            onCheckedChange = { checked ->
                                builtinEnabled = checked
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        SignatureProvider.setBuiltinEnabled(checked)
                                        if (!checked) {
                                            val selected = ConfigUtils.readString("useSignConfigId", "") ?: ""
                                            if (SignatureProvider.isBuiltin(selected)) {
                                                ConfigUtils.writeString("useSignConfigId", "")
                                                ConfigUtils.writeInt("useSignConfig", 0)
                                            }
                                        }
                                    }
                                    reload()
                                }
                            }
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        val editing = form
        if (editing != null) {
            LaunchedEffect(editing) {
                formClosing = false
                formBack.snapTo(0f)
            }
            // 密钥库密码稳定后自动读取别名列表；保留输入框右侧按钮用于手动刷新。
            LaunchedEffect(editing, editing.key, editing.aliasFollowsName) {
                if (editing.aliasFollowsName || editing.key.isBlank()) return@LaunchedEffect
                delay(600)
                if (!editing.loadingAliases && !editing.aliasesLoaded && editing.aliasesError == null) {
                    loadAliases(editing)
                }
            }
            val closeForm: () -> Unit = {
                if (!formClosing) {
                    formClosing = true
                    scope.launch {
                        formBack.animateTo(1f, fpaTween(FpaMotion.SIGNATURE_FORM_CLOSE))
                        form = null
                        formClosing = false
                        formBack.snapTo(0f)
                    }
                }
            }
            // 关闭动画进行期间吞掉返回，避免手势穿透外层页面直接结束宿主 Activity
            BackHandler(enabled = formClosing) { }
            // 在绘制阶段读取手势进度，避免每个返回事件触发整页重组
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .fpaPredictiveBackDim(
                        progress = { formBack.value },
                        color = animationColor,
                        maxAlpha = FpaMotion.BACK_DIM_SHEET
                    )
            ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .fpaPredictiveBackTransform { formBack.value }
            ) {
            FpaPage(
                title = context.getString(R.string.signature_edit_title),
                onBack = closeForm,
                backEnabled = false
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = spacing.horizontal)
                ) {
                    SettingsField(
                        value = editing.name,
                        onValueChange = {
                            editing.name = it
                            if (editing.aliasFollowsName) editing.alias = it
                        },
                        label = context.getString(R.string.signature_label_name)
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsField(
                        value = editing.key,
                        onValueChange = {
                            editing.key = it
                            if (editing.aliasKeyFollowsKey) editing.aliasKey = it
                            editing.aliasRequestId += 1
                            editing.loadingAliases = false
                            editing.aliases = emptyList()
                            editing.aliasesLoaded = false
                            editing.aliasesError = null
                        },
                        label = context.getString(R.string.signature_label_store_key),
                        visualTransformation = if (editing.showStoreKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            Text(
                                text = stringResource(
                                    if (editing.showStoreKey) R.string.signature_hide_password
                                    else R.string.signature_show_password
                                ),
                                style = MiuixTheme.textStyles.footnote1,
                                color = accent,
                                modifier = Modifier
                                    .clickable { editing.showStoreKey = !editing.showStoreKey }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsField(
                        value = if (editing.aliasFollowsName) editing.name else editing.alias,
                        onValueChange = { if (!editing.aliasFollowsName) editing.alias = it },
                        label = context.getString(R.string.signature_label_alias),
                        readOnly = editing.aliasFollowsName,
                        trailingIcon = if (!editing.aliasFollowsName) {
                            {
                                Text(
                                    text = stringResource(
                                        if (editing.loadingAliases) R.string.signature_loading_aliases_short
                                        else R.string.signature_load_aliases
                                    ),
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = accent,
                                    modifier = Modifier
                                        .clickable(enabled = !editing.loadingAliases) { loadAliases(editing) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        } else null
                    )
                    if (editing.loadingAliases) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.signature_loading_aliases),
                            style = MiuixTheme.textStyles.footnote2,
                            color = colors.onSurfaceVariantSummary
                        )
                    }
                    editing.aliasesError?.let { error ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = error,
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.error
                        )
                    }
                    if (!editing.aliasFollowsName && editing.aliases.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                editing.aliases.forEach { item ->
                                    val selected = editing.alias == item
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { editing.alias = item }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = item,
                                            style = MiuixTheme.textStyles.body2,
                                            color = if (selected) accent else colors.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (selected) {
                                            Text(
                                                text = "✓",
                                                style = MiuixTheme.textStyles.subtitle,
                                                color = accent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SwitchRow(
                        title = stringResource(R.string.signature_alias_follow_name),
                        summary = stringResource(R.string.signature_alias_follow_name_summary),
                        checked = editing.aliasFollowsName,
                        onCheckedChange = { checked ->
                            editing.aliasFollowsName = checked
                            editing.alias = editing.name
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsField(
                        value = if (editing.aliasKeyFollowsKey) editing.key else editing.aliasKey,
                        onValueChange = { if (!editing.aliasKeyFollowsKey) editing.aliasKey = it },
                        label = context.getString(R.string.signature_label_alias_key),
                        readOnly = editing.aliasKeyFollowsKey,
                        visualTransformation = if (editing.showAliasKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            Text(
                                text = stringResource(
                                    if (editing.showAliasKey) R.string.signature_hide_password
                                    else R.string.signature_show_password
                                ),
                                style = MiuixTheme.textStyles.footnote1,
                                color = accent,
                                modifier = Modifier
                                    .clickable { editing.showAliasKey = !editing.showAliasKey }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    SwitchRow(
                        title = stringResource(R.string.signature_alias_key_follow_store),
                        summary = stringResource(R.string.signature_alias_key_follow_store_summary),
                        checked = editing.aliasKeyFollowsKey,
                        onCheckedChange = { checked ->
                            editing.aliasKeyFollowsKey = checked
                            editing.aliasKey = editing.key
                        }
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            val name = editing.name.trim()
                            val storeKey = editing.key.trim()
                            val alias = if (editing.aliasFollowsName) name else editing.alias.trim()
                            val aliasKey = if (editing.aliasKeyFollowsKey) storeKey else editing.aliasKey.trim()
                            editing.name = name
                            editing.key = storeKey
                            editing.alias = alias
                            editing.aliasKey = aliasKey
                            val bytes = editing.jksBytes
                            val existing = editing.existing
                            val validationError: String? = when {
                                name.isEmpty() -> context.getString(R.string.signature_error_name_empty)
                                storeKey.isEmpty() -> context.getString(R.string.signature_error_store_key_empty)
                                alias.isEmpty() -> context.getString(R.string.signature_error_alias_empty)
                                aliasKey.isEmpty() -> context.getString(R.string.signature_error_alias_key_empty)
                                existing == null && bytes == null -> context.getString(R.string.signature_missing_file)
                                else -> {
                                    val code = if (existing != null) {
                                        SigningUtils.validateKeyStore(existing.path, storeKey, alias, aliasKey)
                                    } else {
                                        SigningUtils.validateKeyStore(bytes!!, storeKey, alias, aliasKey)
                                    }
                                    when (code) {
                                        null -> null
                                        "alias_missing" -> context.getString(R.string.signature_error_alias_missing)
                                        "alias_key_invalid" -> context.getString(R.string.signature_error_alias_key_invalid)
                                        else -> context.getString(R.string.signature_error_store_invalid)
                                    }
                                }
                            }
                            if (validationError != null) {
                                notice = validationError
                            } else {
                                val config = existing ?: SignConfig()
                                config.name = name
                                config.key = storeKey
                                config.alias = alias
                                config.aliasKey = aliasKey
                                try {
                                    if (existing != null) {
                                        SignatureProvider.updateCustomSignature(config)
                                    } else {
                                        SignatureProvider.addNewCustomSignature(config, bytes!!)
                                    }
                                    notice = context.getString(R.string.signature_saved)
                                    reload()
                                    form = null
                                } catch (t: Throwable) {
                                    notice = context.getString(
                                        R.string.signature_save_failed_format,
                                        t.message ?: t.toString()
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = stringResource(R.string.common_save), style = MiuixTheme.textStyles.button)
                    }
                    if (editing.existing != null) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            text = stringResource(R.string.signature_delete_this),
                            onClick = { deleteTarget = editing.existing },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(
                        Modifier.height(
                            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp
                        )
                    )
                }
            }
            }
            }
        }

        val deleting = deleteTarget
        if (deleting != null) {
            FpaMessageDialog(
                title = stringResource(R.string.signature_delete_title),
                message = stringResource(R.string.signature_delete_confirm_format, deleting.name ?: ""),
                confirmText = stringResource(R.string.common_delete),
                dismissText = stringResource(R.string.dialog_cancel),
                onConfirm = {
                    SignatureProvider.removeCustomSignature(deleting.p_custom_id)
                    deleteTarget = null
                    form = null
                    reload()
                },
                onDismiss = { deleteTarget = null }
            )
        }

        val message = notice
        if (message != null) {
            FpaMessageDialog(
                title = context.getString(R.string.dialog_hint_title),
                message = message,
                confirmText = context.getString(R.string.dialog_ok),
                onConfirm = { notice = null },
                onDismiss = { notice = null }
            )
        }
    }
}

private class SignatureForm(val existing: SignConfig?, val jksBytes: ByteArray?) {
    var name by mutableStateOf(existing?.name ?: "")
    var key by mutableStateOf(existing?.key ?: "")
    var alias by mutableStateOf(existing?.alias ?: "")
    var aliasKey by mutableStateOf(existing?.aliasKey ?: "")
    var showStoreKey by mutableStateOf(false)
    var showAliasKey by mutableStateOf(false)
    var aliasFollowsName by mutableStateOf(false)
    var aliasKeyFollowsKey by mutableStateOf(false)
    var aliases by mutableStateOf<List<String>>(emptyList())
    var loadingAliases by mutableStateOf(false)
    var aliasRequestId by mutableStateOf(0)
    var aliasesLoaded by mutableStateOf(false)
    var aliasesError by mutableStateOf<String?>(null)
}

@Composable
private fun SettingsField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    readOnly: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = label,
        singleLine = true,
        readOnly = readOnly,
        visualTransformation = visualTransformation,
        trailingIcon = trailingIcon
    )
}

/** 签名管理页宿主 Activity。 */
class SignatureActivity : FpaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FpaPageTheme {
                SignatureScreen(onBack = { finish() })
            }
        }
    }
}
