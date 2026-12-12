package com.android.purebilibili.core.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.purebilibili.R
import com.android.purebilibili.core.store.TempFollowStore
import com.android.purebilibili.core.store.TempFollowUp
import com.android.purebilibili.core.ui.AppContentColors
import com.android.purebilibili.core.ui.AppStatusPillBus
import com.android.purebilibili.core.ui.AppSurfaceTokens
import com.android.purebilibili.core.ui.AppModalBottomSheet
import kotlinx.coroutines.launch

/** 关注按钮的两种手势：短按沿用原关注流程，长按打开关注方式弹层。 */
internal data class FollowPressActions(
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)?,
    val isTempFollowed: Boolean,
)

/**
 * 共享关注手势：短按仍走原有（取消关注会二次确认）逻辑；长按弹出
 * 「临时关注 / 正常关注」选择层，临时关注只写本地存储，不触碰 B 站接口。
 */
@Composable
internal fun rememberFollowPressActions(
    targetKey: Any,
    mid: Long,
    userName: String,
    isFollowing: Boolean,
    onFollowClick: () -> Unit,
    face: String = "",
): FollowPressActions {
    val shortPress = rememberFollowActionWithConfirmation(
        targetKey = targetKey,
        userName = userName,
        isFollowing = isFollowing,
        onFollowClick = onFollowClick,
    )
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ups by TempFollowStore.ups.collectAsState()
    val isTempFollowed = ups.any { up -> up.mid == mid }
    var sheetOpen by remember(targetKey) { mutableStateOf(false) }

    // 真正关注成功后临时关注失去意义，顺手清掉，避免推荐流重复提权。
    LaunchedEffect(isFollowing, mid) {
        if (isFollowing) TempFollowStore.remove(context.applicationContext, mid)
    }

    if (sheetOpen) {
        TempFollowSheet(
            userName = userName,
            isFollowing = isFollowing,
            isTempFollowed = isTempFollowed,
            onDismiss = { sheetOpen = false },
            onToggleTempFollow = {
                sheetOpen = false
                val appContext = context.applicationContext
                val displayName = userName.ifBlank { mid.toString() }
                scope.launch {
                    if (isTempFollowed) {
                        TempFollowStore.remove(appContext, mid)
                        AppStatusPillBus.showOrToast(
                            context,
                            context.getString(R.string.tf_toast_temp_removed, displayName),
                        )
                    } else {
                        TempFollowStore.add(
                            appContext,
                            TempFollowUp(
                                mid = mid,
                                name = userName,
                                face = face,
                                addedAtMs = System.currentTimeMillis(),
                            ),
                        )
                        AppStatusPillBus.showOrToast(
                            context,
                            context.getString(R.string.tf_toast_temp_added, displayName),
                        )
                    }
                }
            },
            onNormalFollow = {
                sheetOpen = false
                shortPress()
            },
        )
    }

    return FollowPressActions(
        onClick = shortPress,
        onLongClick = { sheetOpen = true },
        isTempFollowed = isTempFollowed,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TempFollowSheet(
    userName: String,
    isFollowing: Boolean,
    isTempFollowed: Boolean,
    onDismiss: () -> Unit,
    onToggleTempFollow: () -> Unit,
    onNormalFollow: () -> Unit,
) {
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { revealed = true }

    val accent = AppContentColors.accent()
    val displayName = userName.ifBlank { stringResource(R.string.tf_sheet_unknown_up) }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AppSurfaceTokens.surface(),
        contentColor = AppContentColors.primaryText(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 10.dp),
        ) {
            SheetHeader(
                displayName = displayName,
                revealed = revealed,
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (!isFollowing) {
                SheetOption(
                    revealed = revealed,
                    index = 0,
                    icon = if (isTempFollowed) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                    title = if (isTempFollowed) {
                        stringResource(R.string.tf_action_temp_remove)
                    } else {
                        stringResource(R.string.tf_action_temp_add)
                    },
                    subtitle = if (isTempFollowed) {
                        stringResource(R.string.tf_action_temp_remove_desc)
                    } else {
                        stringResource(R.string.tf_action_temp_add_desc)
                    },
                    tint = accent,
                    onClick = onToggleTempFollow,
                )
            }
            SheetOption(
                revealed = revealed,
                index = 1,
                icon = if (isFollowing) Icons.Outlined.PersonRemove else Icons.Outlined.PersonAdd,
                title = if (isFollowing) {
                    stringResource(R.string.tf_action_normal_remove)
                } else {
                    stringResource(R.string.tf_action_normal_add)
                },
                subtitle = if (isFollowing) {
                    stringResource(R.string.tf_action_normal_remove_desc)
                } else {
                    stringResource(R.string.tf_action_normal_add_desc)
                },
                tint = if (isFollowing) AppContentColors.secondaryText() else accent,
                onClick = onNormalFollow,
            )
            Spacer(modifier = Modifier.height(6.dp))
            AppSheetCancelRow(
                revealed = revealed,
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun SheetHeader(
    displayName: String,
    revealed: Boolean,
) {
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "tempFollowSheetHeader",
    )
    val accent = AppContentColors.accent()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = progress
                translationY = (1f - progress) * 16.dp.toPx()
            }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            AppText(
                text = displayName.take(1),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = accent,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            AppText(
                text = displayName,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = AppContentColors.primaryText(),
                maxLines = 1,
            )
            AppText(
                text = stringResource(R.string.tf_sheet_hint),
                style = MaterialTheme.typography.bodySmall,
                color = AppContentColors.secondaryText(),
            )
        }
    }
}

@Composable
private fun SheetOption(
    revealed: Boolean,
    index: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(
            durationMillis = 260,
            delayMillis = 40 + index * 60,
            easing = FastOutSlowInEasing,
        ),
        label = "tempFollowSheetOption$index",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 3.dp)
            .graphicsLayer {
                alpha = progress
                translationY = (1f - progress) * 22.dp.toPx()
            }
            .clip(RoundedCornerShape(16.dp))
            .background(AppSurfaceTokens.surfaceContainer().copy(alpha = 0.7f))
            .appActionClickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            AppIcon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            AppText(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = AppContentColors.primaryText(),
                maxLines = 1,
            )
            AppText(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = AppContentColors.secondaryText(),
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun AppSheetCancelRow(
    revealed: Boolean,
    onClick: () -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(durationMillis = 240, delayMillis = 160, easing = FastOutSlowInEasing),
        label = "tempFollowSheetCancel",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .graphicsLayer {
                alpha = progress
                translationY = (1f - progress) * 22.dp.toPx()
            }
            .clip(RoundedCornerShape(16.dp))
            .appActionClickable(onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        AppText(
            text = stringResource(R.string.tf_action_cancel),
            style = MaterialTheme.typography.labelLarge,
            color = AppContentColors.secondaryText(),
        )
    }
}
