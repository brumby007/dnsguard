package com.dnsguard

import com.dnsguard.core.RuleImporter
import com.dnsguard.data.RuleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchImportTest {

    @Test
    fun `mixed formats parsed correctly`() {
        val text = """
            ! 这是注释
            # 这也是注释
            ||a.example^
            b.example
            0.0.0.0 c.example d.example
            @@||ok.example^
            /ad\d+\.example/
            ||a.example^
        """.trimIndent()

        val rules = RuleImporter.parseLines(text, 0)

        // a / b / c / d / ok白名单 / 正则 = 6 条，重复的 a 被去重
        assertEquals(6, rules.size)
        assertEquals(1, rules.count { it.whitelist })
        assertEquals(1, rules.count { it.kind == RuleKind.REGEX })
        assertTrue(rules.any { it.pattern == "a.example" })
        assertTrue(rules.any { it.pattern == "b.example" })
        assertTrue(rules.any { it.pattern == "c.example" })
        assertTrue(rules.any { it.pattern == "d.example" })
        assertTrue(rules.any { it.pattern == "ok.example" && it.whitelist })
    }

    @Test
    fun `duplicate lines collapse`() {
        val text = "ads.example.com\nads.example.com\n||ads.example.com^"
        val rules = RuleImporter.parseLines(text, 0)
        // 第 1 行与第 3 行 raw 不同但 pattern 相同，两条都会入库（数据库 raw 唯一）
        assertEquals(2, rules.size)
        assertTrue(rules.all { it.pattern == "ads.example.com" })
    }

    @Test
    fun `garbage lines ignored`() {
        val text = """
            this is a sentence
            ||
            123
            ..bad..
            ||good.example^
        """.trimIndent()
        val rules = RuleImporter.parseLines(text, 0)
        assertEquals(1, rules.size)
        assertEquals("good.example", rules[0].pattern)
    }

    @Test
    fun `crlf line endings handled`() {
        val text = "||crlf1.example^\r\n||crlf2.example^\r\n"
        val rules = RuleImporter.parseLines(text, 0)
        assertEquals(2, rules.size)
        assertEquals("crlf1.example", rules[0].pattern)
        assertEquals("crlf2.example", rules[1].pattern)
    }
}
