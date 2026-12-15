package com.android.purebilibili.feature.plugin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpTagRulePolicyTest {

    private fun rule(
        mid: Long = 0L,
        name: String = "",
        mode: UpTagRuleMode = UpTagRuleMode.BLACKLIST,
        tags: List<String> = listOf("原神"),
    ) = UpTagRule(mid = mid, upName = name, mode = mode, tags = tags)

    @Test
    fun keywordsSplitOnCommonSeparatorsAndDedupe() {
        assertEquals(
            listOf("原神", "攻略", "杂谈"),
            parseUpTagKeywords(" 原神，攻略、杂谈,原神 "),
        )
        assertEquals(emptyList(), parseUpTagKeywords("  ,、  "))
    }

    @Test
    fun ruleLookupPrefersMidThenFallsBackToName() {
        val byMid = rule(mid = 100L, name = "某UP")
        val byName = rule(mid = 0L, name = "Another")
        val rules = listOf(byName, byMid)

        assertEquals(byMid, findUpTagRule(rules, 100L, "改了昵称"))
        assertEquals(byName, findUpTagRule(rules, 0L, "another"))
        assertNull(findUpTagRule(rules, 999L, "陌生人"))
        assertNull(findUpTagRule(emptyList(), 100L, "某UP"))
    }

    @Test
    fun blacklistDropsMatchedTagsAndKeepsOthers() {
        val blacklist = rule(mode = UpTagRuleMode.BLACKLIST, tags = listOf("广告"))
        assertFalse(
            resolveUpTagKeepDecision(
                blacklist,
                VideoTagLookup(listOf("生活", "广告合作")),
                strictWhitelist = false,
            )
        )
        assertTrue(
            resolveUpTagKeepDecision(
                blacklist,
                VideoTagLookup(listOf("生活", "手书")),
                strictWhitelist = false,
            )
        )
    }

    @Test
    fun whitelistKeepsOnlyMatchedTags() {
        val whitelist = rule(mode = UpTagRuleMode.WHITELIST, tags = listOf("原神"))
        assertTrue(
            resolveUpTagKeepDecision(
                whitelist,
                VideoTagLookup(listOf("原神", "攻略")),
                strictWhitelist = false,
            )
        )
        assertFalse(
            resolveUpTagKeepDecision(
                whitelist,
                VideoTagLookup(listOf("崩坏", "杂谈")),
                strictWhitelist = false,
            )
        )
    }

    @Test
    fun whitelistEmptyTagsFollowsStrictSwitch() {
        val whitelist = rule(mode = UpTagRuleMode.WHITELIST, tags = listOf("原神"))
        assertTrue(
            resolveUpTagKeepDecision(whitelist, VideoTagLookup(emptyList()), strictWhitelist = false)
        )
        assertFalse(
            resolveUpTagKeepDecision(whitelist, VideoTagLookup(emptyList()), strictWhitelist = true)
        )
    }

    @Test
    fun failedOrUnknownLookupAlwaysKeepsItem() {
        val blacklist = rule(mode = UpTagRuleMode.BLACKLIST, tags = listOf("广告"))
        val whitelist = rule(mode = UpTagRuleMode.WHITELIST, tags = listOf("原神"))
        assertTrue(resolveUpTagKeepDecision(blacklist, null, strictWhitelist = true))
        assertTrue(resolveUpTagKeepDecision(whitelist, null, strictWhitelist = true))
        assertTrue(
            resolveUpTagKeepDecision(
                whitelist,
                VideoTagLookup(tags = emptyList(), failed = true),
                strictWhitelist = true,
            )
        )
    }

    @Test
    fun editingRuleReplacesItInPlace() {
        val other = rule(mid = 200L, tags = listOf("其他"))
        val old = rule(mid = 100L, tags = listOf("广告"))
        val edited = old.copy(tags = listOf("原神"), mode = UpTagRuleMode.WHITELIST)

        assertEquals(listOf(other, edited), upsertUpTagRule(listOf(other, old), edited, replacing = old))
    }

    @Test
    fun savingSameTargetOverwritesWithoutDuplicating() {
        val old = rule(mid = 100L, tags = listOf("广告"))
        val updated = old.copy(tags = listOf("原神"))

        assertEquals(listOf(updated), upsertUpTagRule(listOf(old), updated))
    }

    @Test
    fun editingToAnotherTargetDropsTheOldEntry() {
        val old = rule(mid = 100L)
        val other = rule(mid = 200L, tags = listOf("其他"))
        val moved = rule(mid = 300L)

        assertEquals(listOf(other, moved), upsertUpTagRule(listOf(old, other), moved, replacing = old))
    }
}
