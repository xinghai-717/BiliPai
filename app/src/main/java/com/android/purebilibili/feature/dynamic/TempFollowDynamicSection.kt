package com.android.purebilibili.feature.dynamic

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.purebilibili.R
import com.android.purebilibili.core.network.NetworkModule
import com.android.purebilibili.core.store.TempFollowStore
import com.android.purebilibili.core.store.TempFollowUp
import com.android.purebilibili.core.ui.AppContentColors
import com.android.purebilibili.core.ui.AppShapes
import com.android.purebilibili.core.ui.AppSpacingTokens
import com.android.purebilibili.core.ui.ContainerLevel
import com.android.purebilibili.core.ui.components.AppText
import com.android.purebilibili.core.ui.components.PageAwareAsyncImage
import com.android.purebilibili.core.util.FormatUtils
import com.android.purebilibili.core.util.Logger
import com.android.purebilibili.data.model.response.SpaceDynamicItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** 一条「临时推荐」动态：只保留卡片需要的字段，避免把整棵响应带进 UI 层。 */
internal data class TempFollowDynamicEntry(
    val upMid: Long,
    val upName: String,
    val upFace: String,
    val idStr: String,
    val text: String,
    val title: String,
    val cover: String,
    val pubTime: String,
)

private const val TEMP_DYNAMIC_TAG = "TempFollowDynamic"
private const val MAX_TEMP_UPS = 5

/**
 * 临时关注的 UP 主不在关注列表里，关注流不会带他们的动态，
 * 所以这里按 mid 逐个拉一次空间动态，取每人最新一条拼成「临时推荐」区块。
 */
private suspend fun loadTempFollowDynamics(ups: List<TempFollowUp>): List<TempFollowDynamicEntry> =
    coroutineScope {
        ups.take(MAX_TEMP_UPS).map { up ->
            async {
                runCatching { NetworkModule.spaceApi.getSpaceDynamic(up.mid) }
                    .onFailure { Logger.w(TEMP_DYNAMIC_TAG, "拉取 ${up.mid} 动态失败: ${it.message}") }
                    .getOrNull()
                    ?.takeIf { it.code == 0 }
                    ?.data
                    ?.items
                    ?.firstOrNull()
                    ?.toEntry(fallbackMid = up.mid, fallbackName = up.name, fallbackFace = up.face)
            }
        }.awaitAll().filterNotNull()
    }

private fun SpaceDynamicItem.toEntry(
    fallbackMid: Long,
    fallbackName: String,
    fallbackFace: String,
): TempFollowDynamicEntry {
    val author = modules.module_author
    val content = modules.module_dynamic
    val archive = content?.major?.archive
    val opus = content?.major?.opus
    val draw = content?.major?.draw
    val cover = archive?.cover?.takeIf { it.isNotBlank() }
        ?: opus?.pics?.firstOrNull()?.src?.takeIf { it.isNotBlank() }
        ?: draw?.items?.firstOrNull()?.src?.takeIf { it.isNotBlank() }
        ?: content?.major?.article?.covers?.firstOrNull().orEmpty()
    return TempFollowDynamicEntry(
        upMid = author?.mid?.takeIf { it > 0L } ?: fallbackMid,
        upName = author?.name?.takeIf { it.isNotBlank() } ?: fallbackName,
        upFace = author?.face?.takeIf { it.isNotBlank() } ?: fallbackFace,
        idStr = id_str,
        text = content?.desc?.text.orEmpty().trim(),
        title = archive?.title?.takeIf { it.isNotBlank() }
            ?: opus?.title?.takeIf { it.isNotBlank() }
            ?: content?.major?.article?.title.orEmpty(),
        cover = cover,
        pubTime = author?.pub_time.orEmpty(),
    )
}

/**
 * 动态页顶部的「临时推荐」区块：只有存在临时关注时才出现，
 * 每人一条最新动态，点卡片进详情，点作者进主页。
 */
@Composable
internal fun TempFollowDynamicSection(
    onOpenDetail: (String) -> Unit,
    onUserClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ups by TempFollowStore.ups.collectAsStateWithLifecycle()
    var entries by remember { mutableStateOf<List<TempFollowDynamicEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(ups.map { it.mid }) {
        if (ups.isEmpty()) {
            entries = emptyList()
            return@LaunchedEffect
        }
        loading = true
        entries = runCatching { loadTempFollowDynamics(ups) }.getOrDefault(emptyList())
        loading = false
    }

    if (ups.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacingTokens.Medium, vertical = AppSpacingTokens.ExtraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppText(
                text = stringResource(R.string.tf_dynamic_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = AppContentColors.primaryText(),
            )
            Spacer(modifier = Modifier.width(AppSpacingTokens.ExtraSmall))
            AppText(
                text = stringResource(R.string.tf_dynamic_section_subtitle),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = AppContentColors.secondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            loading && entries.isEmpty() -> AppText(
                text = stringResource(R.string.tf_dynamic_loading),
                modifier = Modifier.padding(
                    horizontal = AppSpacingTokens.Medium,
                    vertical = AppSpacingTokens.Small,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = AppContentColors.secondaryText(),
            )
            entries.isEmpty() -> Unit
            else -> entries.forEach { entry ->
                TempFollowDynamicCard(
                    entry = entry,
                    onOpenDetail = onOpenDetail,
                    onUserClick = onUserClick,
                )
            }
        }
    }
}

@Composable
private fun TempFollowDynamicCard(
    entry: TempFollowDynamicEntry,
    onOpenDetail: (String) -> Unit,
    onUserClick: (Long) -> Unit,
) {
    val cardShape = AppShapes.container(ContainerLevel.Card)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppSpacingTokens.Medium, vertical = AppSpacingTokens.ExtraSmall)
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(enabled = entry.idStr.isNotBlank()) { onOpenDetail(entry.idStr) }
            .padding(AppSpacingTokens.Small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                .clickable(enabled = entry.upMid > 0L) { onUserClick(entry.upMid) },
        ) {
            if (entry.upFace.isNotBlank()) {
                PageAwareAsyncImage(
                    model = FormatUtils.fixImageUrl(entry.upFace),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape),
                )
            }
        }
        Spacer(modifier = Modifier.width(AppSpacingTokens.Small))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppText(
                    text = entry.upName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = AppContentColors.primaryText(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.width(AppSpacingTokens.ExtraSmall))
                AppText(
                    text = stringResource(R.string.tf_dynamic_badge),
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(AppContentColors.secondaryText().copy(alpha = 0.14f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = AppContentColors.secondaryText(),
                )
            }
            val preview = entry.text.ifBlank { entry.title }
            if (preview.isNotBlank()) {
                AppText(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppContentColors.primaryText(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entry.pubTime.isNotBlank()) {
                AppText(
                    text = entry.pubTime,
                    style = MaterialTheme.typography.labelSmall,
                    color = AppContentColors.secondaryText(),
                    maxLines = 1,
                )
            }
        }
        if (entry.cover.isNotBlank()) {
            Spacer(modifier = Modifier.width(AppSpacingTokens.Small))
            PageAwareAsyncImage(
                model = FormatUtils.fixImageUrl(entry.cover),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 72.dp, height = 48.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        }
    }
}
