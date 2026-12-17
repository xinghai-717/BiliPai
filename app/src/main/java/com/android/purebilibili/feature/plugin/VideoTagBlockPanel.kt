package com.android.purebilibili.feature.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.purebilibili.R
import com.android.purebilibili.core.ui.AdaptiveLoadingIndicator
import com.android.purebilibili.core.ui.AppChromeSizeTokens
import com.android.purebilibili.core.ui.AppContentColors
import com.android.purebilibili.core.ui.AppSpacingTokens
import com.android.purebilibili.core.ui.AppStatusPillBus
import com.android.purebilibili.core.ui.components.AppIcon
import com.android.purebilibili.core.ui.components.AppText
import com.android.purebilibili.core.ui.rememberAppVisibilityOffIcon
import kotlinx.coroutines.launch

/**
 * 长按菜单里的「获取视频标签」面板：拉取该视频真实标签，点标签即加入
 * 去广告增强的「视频标签屏蔽词」。首页长按与 UP 主页长按共用。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VideoTagBlockPanel(
    bvid: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember(bvid) { mutableStateOf(true) }
    var failureReason by remember(bvid) { mutableStateOf<String?>(null) }
    var tags by remember(bvid) { mutableStateOf<List<String>>(emptyList()) }
    var reloadKey by remember(bvid) { mutableStateOf(0) }
    var blockedTags by remember(bvid) { mutableStateOf<Set<String>>(emptySet()) }
    var pendingTags by remember(bvid) { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(bvid, reloadKey) {
        loading = true
        failureReason = null
        // 先拿到现有屏蔽词，已屏蔽的标签才能正确显示为可撤销状态。
        blockedTags = VideoTagBlockService.blockedTags(context)
        VideoTagBlockService.loadTags(bvid)
            .onSuccess { tags = it }
            .onFailure { failureReason = it.message.orEmpty().ifBlank { "unknown" } }
        loading = false
    }

    Column(modifier = modifier.fillMaxWidth()) {
        when {
            loading -> VideoTagStatusRow(
                text = stringResource(R.string.w15_ad_video_tags_loading),
                showSpinner = true,
            )
            failureReason != null -> VideoTagStatusRow(
                text = stringResource(
                    R.string.w15_ad_video_tags_failed,
                    failureReason.orEmpty().take(64),
                ),
                onClick = { reloadKey += 1 },
            )
            tags.isEmpty() -> VideoTagStatusRow(text = stringResource(R.string.w15_ad_video_tags_empty))
            else -> {
                AppText(
                    text = stringResource(R.string.w15_ad_video_tags_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppContentColors.secondaryText(),
                    modifier = Modifier.padding(
                        horizontal = AppSpacingTokens.Large + AppSpacingTokens.ExtraSmall,
                        vertical = AppSpacingTokens.ExtraSmall,
                    ),
                )
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = AppSpacingTokens.Large + AppSpacingTokens.ExtraSmall,
                            vertical = AppSpacingTokens.ExtraSmall,
                        ),
                    horizontalArrangement = Arrangement.spacedBy(AppSpacingTokens.Small),
                    verticalArrangement = Arrangement.spacedBy(AppSpacingTokens.Small),
                ) {
                    tags.forEach { tag ->
                        VideoTagChip(
                            text = tag,
                            blocked = tag in blockedTags,
                            busy = tag in pendingTags,
                            onClick = {
                                if (tag in pendingTags) return@VideoTagChip
                                val blocked = tag in blockedTags
                                pendingTags = pendingTags + tag
                                scope.launch {
                                    if (blocked) {
                                        when (VideoTagBlockService.removeBlockedTag(context, tag)) {
                                            VideoTagBlockResult.REMOVED -> {
                                                blockedTags = blockedTags - tag
                                                AppStatusPillBus.showOrToast(
                                                    context,
                                                    context.getString(R.string.w15_ad_video_tags_unblocked_fmt, tag),
                                                )
                                            }
                                            VideoTagBlockResult.ABSENT -> {
                                                blockedTags = blockedTags - tag
                                                AppStatusPillBus.showOrToast(
                                                    context,
                                                    context.getString(R.string.w15_ad_video_tags_absent_fmt, tag),
                                                )
                                            }
                                            else -> AppStatusPillBus.showOrToast(
                                                context,
                                                context.getString(R.string.w15_ad_video_tags_write_failed),
                                            )
                                        }
                                    } else {
                                        when (VideoTagBlockService.addBlockedTag(context, tag)) {
                                            VideoTagBlockResult.ADDED -> {
                                                blockedTags = blockedTags + tag
                                                AppStatusPillBus.showOrToast(
                                                    context,
                                                    context.getString(R.string.w15_ad_video_tags_blocked_fmt, tag),
                                                )
                                            }
                                            VideoTagBlockResult.EXISTS -> {
                                                blockedTags = blockedTags + tag
                                                AppStatusPillBus.showOrToast(
                                                    context,
                                                    context.getString(R.string.w15_ad_video_tags_exists_fmt, tag),
                                                )
                                            }
                                            else -> AppStatusPillBus.showOrToast(
                                                context,
                                                context.getString(R.string.w15_ad_video_tags_write_failed),
                                            )
                                        }
                                    }
                                    pendingTags = pendingTags - tag
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoTagStatusRow(
    text: String,
    showSpinner: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = AppChromeSizeTokens.MinimumTouchTarget)
        .padding(
            horizontal = AppSpacingTokens.Large + AppSpacingTokens.ExtraSmall,
            vertical = AppSpacingTokens.ExtraSmall,
        )
    val rowModifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacingTokens.Small),
    ) {
        if (showSpinner) {
            AdaptiveLoadingIndicator(
                color = AppContentColors.accent(),
                size = AppSpacingTokens.Large,
            )
        }
        AppText(
            text = text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (onClick != null) AppContentColors.accent() else AppContentColors.secondaryText(),
        )
    }
}

@Composable
private fun VideoTagChip(
    text: String,
    blocked: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
) {
    val accent = if (blocked) AppContentColors.error() else AppContentColors.accent()
    val blockedIcon = rememberAppVisibilityOffIcon()
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(accent.copy(alpha = if (blocked) 0.18f else 0.10f))
            .clickable(enabled = !busy, onClick = onClick)
            .padding(
                horizontal = AppSpacingTokens.Medium,
                vertical = AppSpacingTokens.Small,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacingTokens.ExtraSmall),
    ) {
        if (blocked) {
            AppIcon(
                imageVector = blockedIcon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
        }
        AppText(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = accent,
        )
    }
}
