package fpa.ui.pages

import android.os.Bundle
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.R
import `fun`.fpa.patcher.SignConfig
import `fun`.fpa.provider.SignatureProvider
import `fun`.fpa.utils.DataUtils
import `fun`.fpa.utils.SigningUtils
import `fun`.fpa.utils.SystemFileSelector
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.res.stringResource

/** 签名管理页（原来的 SignatureEditDialog）。 */
@Composable
fun SignatureScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val spacing = LocalUiSpacing.current

    var signatures by remember { mutableStateOf(SignatureProvider.getSignatures()) }
    var form by remember { mutableStateOf<SignatureForm?>(null) }
    var deleteTarget by remember { mutableStateOf<SignConfig?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun reload() {
        signatures = SignatureProvider.getSignatures()
    }

    Box(modifier = Modifier.fillMaxSize()) {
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
                            try {
                                val input = context.contentResolver.openInputStream(file.uri)
                                if (input == null) throw IllegalStateException(context.getString(R.string.common_file_open_failed))
                                val bytes = input.use { DataUtils.readAllBytes(it) }
                                form = SignatureForm(existing = null, jksBytes = bytes)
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
                    Text(text = stringResource(R.string.signature_add), style = MiuixTheme.textStyles.button)
                }
                Spacer(Modifier.height(spacing.listGap))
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
                Spacer(Modifier.height(24.dp))
            }
        }

        val editing = form
        if (editing != null) {
            BackHandler { form = null }
            FpaPage(title = context.getString(R.string.signature_edit_title), onBack = { form = null }) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = spacing.horizontal)
                ) {
                    SettingsField(
                        value = editing.name,
                        onValueChange = { editing.name = it },
                        label = context.getString(R.string.signature_label_name)
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsField(
                        value = editing.key,
                        onValueChange = { editing.key = it },
                        label = context.getString(R.string.signature_label_store_key)
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsField(
                        value = editing.alias,
                        onValueChange = { editing.alias = it },
                        label = context.getString(R.string.signature_label_alias)
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsField(
                        value = editing.aliasKey,
                        onValueChange = { editing.aliasKey = it },
                        label = context.getString(R.string.signature_label_alias_key)
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            val name = editing.name.trim()
                            val storeKey = editing.key.trim()
                            val alias = editing.alias.trim()
                            val aliasKey = editing.aliasKey.trim()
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
}

@Composable
private fun SettingsField(value: String, onValueChange: (String) -> Unit, label: String) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = label,
        singleLine = true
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
