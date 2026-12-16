package com.android.purebilibili.feature.space

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.purebilibili.R
import com.android.purebilibili.core.ui.AppChromeSizeTokens
import com.android.purebilibili.core.ui.AppContentColors
import com.android.purebilibili.core.ui.AppModalBottomSheet
import com.android.purebilibili.core.ui.AppSpacingTokens
import com.android.purebilibili.core.ui.AppSurfaceTokens
import com.android.purebilibili.core.ui.components.AppHorizontalDivider
import com.android.purebilibili.core.ui.components.AppIcon
import com.android.purebilibili.core.ui.components.AppText
import com.android.purebilibili.feature.plugin.VideoTagBlockPanel

/**
 * UP 主页长按投稿视频后的菜单：只要保证有「获取视频标签」，
 * 其余动作沿用主页卡片本身的手势，不在这里重复。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpaceVideoTagSheet(
    bvid: String,
    videoTitle: String,
    onDismiss: () -> Unit,
) {
    var panelVisible by remember(bvid) { mutableStateOf(false) }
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
            AppText(
                text = videoTitle.ifBlank { bvid },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = AppContentColors.secondaryText(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(
                    horizontal = AppSpacingTokens.PageHorizontal,
                    vertical = AppSpacingTokens.Small,
                ),
            )
            AppHorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                thickness = AppSpacingTokens.Micro / 4,
            )
            if (panelVisible) {
                VideoTagBlockPanel(bvid = bvid)
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AppChromeSizeTokens.MinimumTouchTarget)
                        .clickable { panelVisible = true }
                        .padding(
                            horizontal = AppSpacingTokens.PageHorizontal,
                            vertical = AppSpacingTokens.Medium,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSpacingTokens.Medium),
                ) {
                    AppText(
                        text = stringResource(R.string.w15_ad_get_video_tags),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = AppContentColors.primaryText(),
                    )
                    AppIcon(
                        imageVector = Icons.Rounded.CollectionsBookmark,
                        contentDescription = null,
                        tint = AppContentColors.accent(),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(AppSpacingTokens.Small))
            AppText(
                text = stringResource(R.string.common_cancel),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AppChromeSizeTokens.MinimumTouchTarget)
                    .clickable(onClick = onDismiss)
                    .padding(vertical = AppSpacingTokens.Medium),
                style = MaterialTheme.typography.titleMedium,
                color = AppContentColors.secondaryText(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}
