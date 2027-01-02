package fpa.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import androidx.compose.ui.res.stringResource
import `fun`.fpa.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionDialog(
    title: String,
    message: String,
    confirmText: String,
    dismissText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    WindowDialog(
        show = true,
        title = title,
        onDismissRequest = onDismiss
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = message,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(text = dismissText, onClick = onDismiss)
                    TextButton(text = confirmText, onClick = onConfirm)
                }
            }
        }
    }
}

@Composable
fun DebugNoticeDialog(title: String, message: String, onDismiss: () -> Unit) {
    WindowDialog(
        show = true,
        title = title,
        onDismissRequest = onDismiss
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = message,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(text = stringResource(R.string.common_got_it), onClick = onDismiss)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UserServiceDialog(
    title: String,
    message: String,
    restartText: String,
    onRestart: () -> Unit,
    onDismiss: () -> Unit
) {
    WindowDialog(
        show = true,
        title = title,
        onDismissRequest = onDismiss
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = message,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(text = stringResource(R.string.dialog_cancel), onClick = onDismiss)
                    TextButton(text = restartText, onClick = onRestart)
                }
            }
        }
    }
}
