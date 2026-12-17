package com.android.purebilibili.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.purebilibili.R
import com.android.purebilibili.core.store.TempFollowStore
import com.android.purebilibili.core.store.TempFollowUp
import com.android.purebilibili.core.ui.AppChromeSizeTokens
import com.android.purebilibili.core.ui.AppContentColors
import com.android.purebilibili.core.ui.AppModalBottomSheet
import com.android.purebilibili.core.ui.AppShapes
import com.android.purebilibili.core.ui.AppSpacingTokens
import com.android.purebilibili.core.ui.AppStatusPillBus
import com.android.purebilibili.core.ui.AppSurfaceTokens
import com.android.purebilibili.core.ui.ContainerLevel
import com.android.purebilibili.core.ui.components.AppHorizontalDivider
import com.android.purebilibili.core.ui.components.AppIcon
import com.android.purebilibili.core.ui.components.AppText
import com.android.purebilibili.core.ui.components.PageAwareAsyncImage
import com.android.purebilibili.core.ui.rememberAppClearIcon
import com.android.purebilibili.core.util.FormatUtils
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「我的」页里的临时关注管理：能看到本机记录了哪些 UP 主，并逐个移除。
 * 临时关注只影响推荐流的排序与标注，不写关注列表，所以这里是唯一的出口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TempFollowManageSheet(
    onDismiss: () -> Unit,
    onUpClick: ((Long) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ups by TempFollowStore.ups.collectAsStateWithLifecycle()
    var removingMids by remember { mutableStateOf<Set<Long>>(emptySet()) }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AppSurfaceTokens.surface(),
        contentColor = AppContentColors.primaryText(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = AppSpacingTokens.Medium),
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = AppSpacingTokens.PageHorizontal,
                    vertical = AppSpacingTokens.Small,
                ),
            ) {
                AppText(
                    text = stringResource(R.string.tf_manage_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = AppContentColors.primaryText(),
                )
                AppText(
                    text = if (ups.isEmpty()) {
                        stringResource(R.string.tf_manage_subtitle)
                    } else {
                        stringResource(R.string.tf_manage_count_fmt, ups.size)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppContentColors.secondaryText(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppHorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                thickness = AppSpacingTokens.Micro / 4,
            )
            if (ups.isEmpty()) {
                AppText(
                    text = stringResource(R.string.tf_manage_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppContentColors.secondaryText(),
                    modifier = Modifier.padding(
                        horizontal = AppSpacingTokens.PageHorizontal,
                        vertical = AppSpacingTokens.Large,
                    ),
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(items = ups, key = { it.mid }) { up ->
                        TempFollowManageRow(
                            up = up,
                            removing = up.mid in removingMids,
                            onClick = onUpClick?.let { click -> { click(up.mid) } },
                            onRemove = {
                                if (up.mid !in removingMids) {
                                    removingMids = removingMids + up.mid
                                    scope.launch {
                                        TempFollowStore.remove(context, up.mid)
                                        removingMids = removingMids - up.mid
                                        AppStatusPillBus.showOrToast(
                                            context,
                                            context.getString(
                                                R.string.tf_manage_removed_toast,
                                                up.name.ifBlank {
                                                    context.getString(R.string.tf_sheet_unknown_up)
                                                },
                                            ),
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
            AppText(
                text = stringResource(R.string.tf_manage_close),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AppChromeSizeTokens.MinimumTouchTarget)
                    .clickable(onClick = onDismiss)
                    .padding(vertical = AppSpacingTokens.Medium),
                style = MaterialTheme.typography.titleMedium,
                color = AppContentColors.secondaryText(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun TempFollowManageRow(
    up: TempFollowUp,
    removing: Boolean,
    onClick: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppChromeSizeTokens.MinimumTouchTarget)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(
                horizontal = AppSpacingTokens.PageHorizontal,
                vertical = AppSpacingTokens.Small,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
        ) {
            if (up.face.isNotBlank()) {
                PageAwareAsyncImage(
                    model = FormatUtils.fixImageUrl(up.face),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape),
                )
            }
        }
        Spacer(modifier = Modifier.width(AppSpacingTokens.Small))
        Column(modifier = Modifier.weight(1f)) {
            AppText(
                text = up.name.ifBlank { stringResource(R.string.tf_sheet_unknown_up) },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = AppContentColors.primaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (up.addedAtMs > 0L) {
                AppText(
                    text = stringResource(
                        R.string.tf_manage_added_at_fmt,
                        remember(up.addedAtMs) { formatAddedAt(up.addedAtMs) },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = AppContentColors.secondaryText(),
                    maxLines = 1,
                )
            }
        }
        Spacer(modifier = Modifier.width(AppSpacingTokens.ExtraSmall))
        Row(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(AppShapes.container(ContainerLevel.Pill))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .clickable(enabled = !removing, onClick = onRemove)
                .padding(horizontal = AppSpacingTokens.Medium, vertical = AppSpacingTokens.ExtraSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacingTokens.ExtraSmall),
        ) {
            AppIcon(
                imageVector = rememberAppClearIcon(),
                contentDescription = null,
                tint = AppContentColors.secondaryText(),
                modifier = Modifier.size(14.dp),
            )
            AppText(
                text = stringResource(R.string.tf_manage_remove),
                style = MaterialTheme.typography.labelMedium,
                color = AppContentColors.secondaryText(),
            )
        }
    }
}

private fun formatAddedAt(timestampMs: Long): String =
    runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestampMs))
    }.getOrDefault("")
