package com.android.purebilibili.feature.profile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.purebilibili.R
import com.android.purebilibili.core.network.AccountDeviceFingerprintStore
import com.android.purebilibili.core.store.AccountPortraitStore
import com.android.purebilibili.core.ui.AppAlertDialog
import com.android.purebilibili.core.ui.AppDialogAction
import com.android.purebilibili.core.ui.AppDialogActionTone
import com.android.purebilibili.core.ui.components.AppCheckbox
import com.android.purebilibili.core.ui.components.AppText
import com.android.purebilibili.core.ui.components.AppTextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 账号管理弹窗：展示本机画像设备标识与服务端下发的设备指纹，并提供退出登录
 * 与「退出时同时删除设备指纹」的选项。
 */
@Composable
internal fun AccountManageDialog(
    onDismiss: () -> Unit,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val deviceId = remember(context) { AccountPortraitStore.getOrCreate(context) }
    var fingerprint by remember(context) { mutableStateOf<String?>(null) }
    var deleteFingerprint by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        fingerprint = withContext(Dispatchers.IO) {
            AccountDeviceFingerprintStore.ensureFingerprint(context)
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500L)
            copied = false
        }
    }

    val secondaryColor = MaterialTheme.colorScheme.onSurfaceVariant

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(R.string.account_manage_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppText(
                    text = stringResource(R.string.account_manage_device_id_label),
                    fontSize = 13.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppText(
                        text = deviceId,
                        modifier = Modifier.weight(1f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                    AppTextButton(onClick = {
                        copyToClipboard(context, deviceId)
                        copied = true
                    }) {
                        AppText(stringResource(if (copied) R.string.account_manage_copied else R.string.account_manage_copy))
                    }
                }
                AppText(
                    text = stringResource(R.string.account_manage_device_id_hint),
                    fontSize = 12.sp,
                    color = secondaryColor,
                )

                AppText(
                    text = stringResource(R.string.account_manage_fingerprint_label),
                    modifier = Modifier.padding(top = 4.dp),
                    fontSize = 13.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                )
                val fingerprintText = when {
                    fingerprint == null -> stringResource(R.string.account_manage_fingerprint_loading)
                    fingerprint.isNullOrBlank() -> stringResource(R.string.account_manage_fingerprint_empty)
                    else -> fingerprint.orEmpty()
                }
                AppText(
                    text = fingerprintText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
                AppText(
                    text = stringResource(R.string.account_manage_fingerprint_hint),
                    fontSize = 12.sp,
                    color = secondaryColor,
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { deleteFingerprint = !deleteFingerprint }
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppCheckbox(
                        checked = deleteFingerprint,
                        onCheckedChange = { deleteFingerprint = it },
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
                    AppText(
                        text = stringResource(R.string.account_manage_delete_fingerprint),
                        fontSize = 13.sp,
                    )
                }
            }
        },
        confirmButton = {
            AppDialogAction(
                tone = AppDialogActionTone.DESTRUCTIVE,
                onClick = {
                    if (deleteFingerprint) {
                        scope.launch {
                            AccountDeviceFingerprintStore.reset(context)
                            onDismiss()
                            onLogout()
                        }
                    } else {
                        onDismiss()
                        onLogout()
                    }
                },
            ) {
                AppText(stringResource(R.string.account_manage_logout))
            }
        },
        dismissButton = {
            AppDialogAction(onClick = onDismiss) {
                AppText(stringResource(R.string.common_close))
            }
        },
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("BiliPai device id", text))
}
