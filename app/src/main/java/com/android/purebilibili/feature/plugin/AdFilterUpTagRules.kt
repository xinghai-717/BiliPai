// 文件路径: feature/plugin/AdFilterUpTagRules.kt
package com.android.purebilibili.feature.plugin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Person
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.purebilibili.R
import com.android.purebilibili.core.filter.recordFilteredVideo
import com.android.purebilibili.core.store.ContentFilterReason
import com.android.purebilibili.core.ui.AppAlertDialog
import com.android.purebilibili.core.ui.AppContentColors
import com.android.purebilibili.core.ui.AppShapes
import com.android.purebilibili.core.ui.ContainerLevel
import com.android.purebilibili.core.ui.components.AppFilterChip
import com.android.purebilibili.core.ui.components.AppIcon
import com.android.purebilibili.core.ui.components.AppIconButton
import com.android.purebilibili.core.ui.components.AppOutlinedButton
import com.android.purebilibili.core.ui.components.AppOutlinedTextField
import com.android.purebilibili.core.ui.components.AppSurface
import com.android.purebilibili.core.ui.components.AppSwitchPreference
import com.android.purebilibili.core.ui.components.AppText
import com.android.purebilibili.core.ui.components.AppTextButton
import com.android.purebilibili.core.util.localizedString
import com.android.purebilibili.data.model.response.VideoItem
import kotlinx.serialization.Serializable

/*
 * 按 UP 主的标签白/黑名单（fork 定制「UP 白黑名单推流管理」）。
 *
 * 上游把原「去广告增强」插件合并进 BiliPaiFeedFilterPlugin 后，这里保留 fork 的
 * 规则模型、判定策略与编辑界面，由 BiliPaiFeedFilterPlugin 在标签过滤之后再执行一遍。
 */

/** 从标签加载失败信息（形如 "tags code=-352 ..."）里还原服务端 code，用于判断是否被风控。 */
internal fun resolveVideoTagFailureCode(message: String?): Int {
    if (message.isNullOrBlank()) return 0
    val match = Regex("code=(-?\\d+)").find(message) ?: return 0
    return match.groupValues[1].toIntOrNull() ?: 0
}

/** 按 UP 主找规则：有 mid 优先按 mid 精确匹配，没有 mid 时按昵称匹配。 */
internal fun findUpTagRule(rules: List<UpTagRule>, mid: Long, upName: String): UpTagRule? {
    if (rules.isEmpty()) return null
    if (mid > 0L) {
        rules.firstOrNull { it.mid == mid }?.let { return it }
    }
    val name = upName.trim()
    if (name.isEmpty()) return null
    return rules.firstOrNull { it.mid <= 0L && it.upName.trim().equals(name, ignoreCase = true) }
}

/**
 * 该条目是否保留。
 * - 标签没拿到（失败或超时）：保留，宁放勿杀。
 * - 白名单：命中任一标签才保留；标签为空时按严格模式决定（默认保留）。
 * - 黑名单：命中任一标签即丢弃。
 */
internal fun resolveUpTagKeepDecision(
    rule: UpTagRule,
    lookup: VideoTagLookup?,
    strictWhitelist: Boolean,
): Boolean {
    if (lookup == null || lookup.failed) return true
    val keywords = rule.tags.map(String::trim).filter(String::isNotEmpty)
    if (keywords.isEmpty()) return true
    val matched = lookup.tags.any { tag ->
        keywords.any { keyword -> tag.contains(keyword, ignoreCase = true) }
    }
    return when (rule.mode) {
        UpTagRuleMode.BLACKLIST -> !matched
        UpTagRuleMode.WHITELIST -> matched || (lookup.tags.isEmpty() && !strictWhitelist)
    }
}

/** 标签输入按逗号、顿号、空白拆开，去重并保持顺序。 */
internal fun parseUpTagKeywords(text: String): List<String> =
    text.split(',', '，', '、', ' ', '\n', '\t')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy { it.lowercase() }

/**
 * 写入一条 UP 主标签规则。
 *
 * [replacing] 非空表示编辑已有规则：先按原身份移除该条，再按新身份插入，
 * 这样改名或改 UID 都不会留下旧条目；同身份重复保存则原地替换，保持列表顺序。
 */
internal fun upsertUpTagRule(
    rules: List<UpTagRule>,
    newRule: UpTagRule,
    replacing: UpTagRule? = null,
): List<UpTagRule> {
    val base = if (replacing == null || replacing.sameUpTagTarget(newRule)) {
        rules
    } else {
        rules.filterNot { it.sameUpTagTarget(replacing) }
    }
    val index = base.indexOfFirst { it.sameUpTagTarget(newRule) }
    return if (index >= 0) {
        base.toMutableList().apply { set(index, newRule) }
    } else {
        base + newRule
    }
}

private fun UpTagRule.sameUpTagTarget(other: UpTagRule): Boolean =
    mid == other.mid && displayName == other.displayName

/**
 * 按 UP 主标签白/黑名单过滤；一次只给命中规则的条目拉标签，失败条目保留。
 */
internal suspend fun <T> applyUpTagRules(
    items: List<T>,
    rules: List<UpTagRule>,
    strictWhitelist: Boolean,
    videoTagFilter: VideoTagFilter,
    bvid: (T) -> String,
    asVideoItem: (T) -> VideoItem,
): List<T> {
    if (items.isEmpty() || rules.isEmpty()) return items
    val lookups = videoTagFilter.lookup(
        items = items,
        bvid = bvid,
        needsLookup = { item ->
            val video = asVideoItem(item)
            findUpTagRule(rules, video.owner.mid, video.owner.name) != null
        },
    )
    if (lookups.isEmpty()) return items
    return items.filter { item ->
        val video = asVideoItem(item)
        val rule = findUpTagRule(rules, video.owner.mid, video.owner.name)
        if (rule == null) return@filter true
        val lookup = lookups[bvid(item)]
        if (resolveUpTagKeepDecision(rule, lookup, strictWhitelist)) return@filter true
        recordFilteredVideo(
            item = video,
            reason = ContentFilterReason.TAG,
            matchedRule = rule.tags.joinToString("、").ifBlank { rule.displayName },
        )
        false
    }
}

@Serializable
enum class UpTagRuleMode {
    WHITELIST,
    BLACKLIST,
}

/**
 * 单个 UP 主的标签规则。
 * [mid] 为 0 表示按昵称匹配（用户只输了昵称、没解析到 UID 的情况）。
 */
@Serializable
data class UpTagRule(
    val mid: Long = 0L,
    val upName: String = "",
    val mode: UpTagRuleMode = UpTagRuleMode.BLACKLIST,
    val tags: List<String> = emptyList(),
) {
    val displayName: String get() = upName.ifBlank { "UID:$mid" }
}

private fun UpTagRuleMode.label(): String = localizedString(
    if (this == UpTagRuleMode.WHITELIST) {
        R.string.w15_ad_up_tag_mode_whitelist
    } else {
        R.string.w15_ad_up_tag_mode_blacklist
    },
    if (this == UpTagRuleMode.WHITELIST) "白名单" else "黑名单"
)

private const val UP_TAG_RULE_PREVIEW_LIMIT = 3

/**
 * 「按 UP 主的标签白/黑名单」设置区块：规则列表 + 严格白名单开关 + 编辑对话框。
 * 从 UP 主页「推流管理」进来时会消费一次 [AdFilterUpTagShortcut]，直接打开该 UP 的规则编辑。
 */
@Composable
internal fun AdFilterUpTagRulePreferences(
    rules: List<UpTagRule>,
    strictWhitelist: Boolean,
    onRulesChange: (List<UpTagRule>) -> Unit,
    onStrictWhitelistChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    var dialogVisible by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<UpTagRule?>(null) }
    var presetName by remember { mutableStateOf("") }
    var targetInput by remember { mutableStateOf("") }
    var tagsInput by remember { mutableStateOf("") }
    var whitelistMode by remember { mutableStateOf(false) }

    fun openEditor(rule: UpTagRule?, presetMid: Long = 0L, presetText: String = "") {
        editingRule = rule
        targetInput = when {
            rule != null && rule.mid > 0L -> rule.mid.toString()
            rule != null -> rule.upName
            presetMid > 0L -> presetMid.toString()
            else -> ""
        }
        tagsInput = rule?.tags?.joinToString(", ").orEmpty()
        whitelistMode = rule?.mode == UpTagRuleMode.WHITELIST
        presetName = rule?.displayName ?: presetText.trim()
        dialogVisible = true
    }

    LaunchedEffect(Unit) {
        AdFilterUpTagShortcut.consume()?.let { request ->
            openEditor(
                rule = rules.firstOrNull { it.mid == request.mid && it.mid > 0L },
                presetMid = request.mid,
                presetText = request.upName,
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppShapes.container(ContainerLevel.Field))
                .clickable { expanded = !expanded }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppText(
                text = localizedString(R.string.w15_ad_up_tag_rules, "按 UP 主的标签白/黑名单"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = AppContentColors.accent(),
                modifier = Modifier.weight(1f),
            )
            AppSurface(
                shape = AppShapes.container(ContainerLevel.Pill),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.68f),
            ) {
                AppText(
                    text = localizedString(R.string.w15_ad_count_items_fmt, "${rules.size} 个", rules.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = AppContentColors.secondaryText(),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            AppIcon(
                imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = AppContentColors.secondaryText().copy(alpha = 0.68f),
                modifier = Modifier
                    .padding(start = 6.dp)
                    .size(18.dp),
            )
        }

        val preview = remember(rules) {
            if (rules.isEmpty()) {
                localizedString(R.string.w15_ad_no_up_tag_rules, "还没有按 UP 主配置标签规则")
            } else {
                rules.take(UP_TAG_RULE_PREVIEW_LIMIT).joinToString("、") { rule ->
                    localizedString(
                        R.string.w15_ad_up_tag_rule_summary_fmt,
                        "${rule.displayName} · ${rule.mode.label()}：${rule.tags.joinToString("/")}",
                        rule.displayName,
                        rule.mode.label(),
                        rule.tags.joinToString("/"),
                    )
                }
            }
        }
        AppText(
            text = preview,
            style = MaterialTheme.typography.bodySmall,
            color = AppContentColors.secondaryText(),
        )
        val hiddenCount = (rules.size - UP_TAG_RULE_PREVIEW_LIMIT).coerceAtLeast(0)
        if (!expanded && hiddenCount > 0) {
            AppText(
                text = localizedString(R.string.w15_ad_hidden_more_fmt, "还有 $hiddenCount 个，展开查看全部", hiddenCount),
                style = MaterialTheme.typography.labelSmall,
                color = AppContentColors.accent().copy(alpha = 0.72f),
            )
        }

        if (expanded && rules.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                rules.forEach { rule ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppShapes.container(ContainerLevel.Pill))
                            .clickable { openEditor(rule) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(
                            imageVector = Icons.Outlined.Person,
                            contentDescription = null,
                            tint = AppContentColors.accent(),
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            AppText(
                                text = rule.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppContentColors.primaryText(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            AppText(
                                text = localizedString(
                                    R.string.w15_ad_up_tag_rule_detail_fmt,
                                    "${rule.mode.label()}：${rule.tags.joinToString("、")}",
                                    rule.mode.label(),
                                    rule.tags.joinToString("、"),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = AppContentColors.secondaryText(),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        AppIconButton(
                            onClick = { onRulesChange(rules - rule) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            AppIcon(
                                Icons.Outlined.Close,
                                contentDescription = localizedString(
                                    R.string.w15_remove_item_fmt,
                                    "移除 ${rule.displayName}",
                                    rule.displayName,
                                ),
                                tint = AppContentColors.secondaryText(),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        AppOutlinedButton(onClick = { openEditor(null) }, modifier = Modifier.fillMaxWidth()) {
            AppIcon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            AppText(localizedString(R.string.w15_ad_add_up_tag_rule, "按 UP 主添加标签规则"))
        }

        AppText(
            text = localizedString(R.string.w15_ad_up_tag_note, "白名单只保留命中标签的视频，黑名单丢弃命中标签的视频；标签拉取失败时一律保留。"),
            style = MaterialTheme.typography.bodySmall,
            color = AppContentColors.secondaryText(),
        )

        AppSwitchPreference(
            icon = Icons.Outlined.Check,
            title = localizedString(R.string.w15_ad_up_tag_strict, "严格白名单"),
            subtitle = localizedString(
                R.string.w15_ad_up_tag_strict_sub,
                "白名单模式下，标签为空（拉到但没标签）的视频也隐藏",
            ),
            checked = strictWhitelist,
            onCheckedChange = onStrictWhitelistChange,
            iconTint = AppContentColors.secondaryText(),
        )
    }

    if (dialogVisible) {
        val editing = editingRule
        fun dismiss() {
            dialogVisible = false
            editingRule = null
            presetName = ""
            targetInput = ""
            tagsInput = ""
            whitelistMode = false
        }
        fun save() {
            val target = targetInput.trim()
            val tags = parseUpTagKeywords(tagsInput)
            if (target.isNotEmpty() && tags.isNotEmpty()) {
                val mid = target.toLongOrNull()?.takeIf { it > 0L } ?: 0L
                val newRule = UpTagRule(
                    mid = mid,
                    upName = if (mid > 0L) "" else target,
                    mode = if (whitelistMode) UpTagRuleMode.WHITELIST else UpTagRuleMode.BLACKLIST,
                    tags = tags,
                )
                onRulesChange(upsertUpTagRule(rules, newRule, replacing = editing))
            }
            dismiss()
        }
        AppAlertDialog(
            onDismissRequest = ::dismiss,
            title = {
                AppText(
                    localizedString(
                        if (editing != null) R.string.w15_ad_edit_up_tag_rule else R.string.w15_ad_add_up_tag_rule,
                        if (editing != null) "编辑标签规则" else "按 UP 主添加标签规则",
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (editing != null) {
                        AppText(
                            text = editing.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppContentColors.primaryText(),
                        )
                        AppText(
                            text = if (editing.mid > 0L) {
                                "UID ${editing.mid}"
                            } else {
                                localizedString(R.string.w15_ad_up_tag_match_by_name, "按昵称匹配")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = AppContentColors.secondaryText(),
                        )
                    } else {
                        AppOutlinedTextField(
                            value = targetInput,
                            onValueChange = { targetInput = it },
                            label = { AppText(localizedString(R.string.w15_ad_up_tag_target_label, "UP 主 UID 或昵称")) },
                            placeholder = { AppText(localizedString(R.string.w15_ad_up_tag_target_hint, "填 UID 更准确")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (presetName.isNotBlank()) {
                            AppText(
                                text = presetName,
                                style = MaterialTheme.typography.labelSmall,
                                color = AppContentColors.secondaryText(),
                            )
                        }
                    }
                    AppOutlinedTextField(
                        value = tagsInput,
                        onValueChange = { tagsInput = it },
                        label = { AppText(localizedString(R.string.w15_ad_up_tag_tags_label, "标签")) },
                        placeholder = { AppText(localizedString(R.string.w15_ad_up_tag_tags_hint, "多个标签用逗号分隔")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AppText(
                        text = localizedString(R.string.w15_ad_up_tag_mode_title, "模式"),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppContentColors.secondaryText(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppFilterChip(
                            selected = !whitelistMode,
                            onClick = { whitelistMode = false },
                            label = { AppText(UpTagRuleMode.BLACKLIST.label()) },
                        )
                        AppFilterChip(
                            selected = whitelistMode,
                            onClick = { whitelistMode = true },
                            label = { AppText(UpTagRuleMode.WHITELIST.label()) },
                        )
                    }
                }
            },
            confirmButton = {
                AppTextButton(onClick = ::save) {
                    AppText(localizedString(if (editing != null) R.string.w15_save else R.string.w15_add, "保存"))
                }
            },
            dismissButton = {
                AppTextButton(onClick = ::dismiss) {
                    AppText(localizedString(R.string.w15_cancel, "取消"))
                }
            },
        )
    }
}
