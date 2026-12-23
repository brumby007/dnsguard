package com.dnsguard

import com.dnsguard.data.RuleKind
import com.dnsguard.rules.RuleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleParserTest {

    @Test
    fun `adguard domain anchor`() {
        val r = RuleParser.parse("||ads.example.com^")!!
        assertEquals("ads.example.com", r.pattern)
        assertEquals(RuleKind.SUFFIX, r.kind)
        assertTrue(!r.whitelist)
    }

    @Test
    fun `whitelist`() {
        val r = RuleParser.parse("@@||good.example.com^")!!
        assertTrue(r.whitelist)
        assertEquals("good.example.com", r.pattern)
    }

    @Test
    fun `hosts format`() {
        val r = RuleParser.parse("0.0.0.0 tracker.net")!!
        assertEquals("tracker.net", r.pattern)
    }

    @Test
    fun `hosts with inline comment`() {
        val r = RuleParser.parse("127.0.0.1 ads.net # comment")!!
        assertEquals("ads.net", r.pattern)
    }

    @Test
    fun `important modifier`() {
        val r = RuleParser.parse("||strict.com^\$important")!!
        assertTrue(r.important)
        assertEquals("strict.com", r.pattern)
    }

    @Test
    fun `badfilter ignored`() {
        assertNull(RuleParser.parse("||ads.com^\$badfilter"))
    }

    @Test
    fun `comments ignored`() {
        assertNull(RuleParser.parse("! comment line"))
        assertNull(RuleParser.parse("# hash comment"))
    }

    @Test
    fun `plain domain`() {
        val r = RuleParser.parse("doubleclick.net")!!
        assertEquals("doubleclick.net", r.pattern)
    }

    @Test
    fun `regex rule`() {
        val r = RuleParser.parse("/^ad[0-9]+\\.example\\.com$/")!!
        assertEquals(RuleKind.REGEX, r.kind)
    }

    @Test
    fun `wildcard rule`() {
        val r = RuleParser.parse("*adserver*")!!
        assertEquals(RuleKind.WILDCARD, r.kind)
        assertTrue(Regex(r.pattern).containsMatchIn("myadserverx.com"))
    }

    @Test
    fun `invalid lines dropped`() {
        assertNull(RuleParser.parse(""))
        assertNull(RuleParser.parse("just-a-word"))
        assertNull(RuleParser.parse("0.0.0.0 localhost"))
    }

    @Test
    fun `app modifier`() {
        val r = RuleParser.parse("||ads.com^\$app=com.tencent.mm")!!
        assertNotNull(r.apps)
        assertEquals("com.tencent.mm", r.apps!!.first())
    }
}
