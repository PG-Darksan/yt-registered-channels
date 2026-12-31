package com.pgdarksan.ytregistered

import com.pgdarksan.ytregistered.logic.PickerNavigation
import com.pgdarksan.ytregistered.logic.YouTubePickerPolicy
import com.pgdarksan.ytregistered.logic.YouTubePickerScriptBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubePickerTest {

    private val id = "oi-Vw20fkwQ"

    private fun assertPick(url: String) =
        assertEquals(url, PickerNavigation.Pick(id), YouTubePickerPolicy.classify(url))

    private fun assertBrowse(url: String) =
        assertEquals(url, PickerNavigation.Browse, YouTubePickerPolicy.classify(url))

    private fun assertBlock(url: String?) =
        assertEquals(url, PickerNavigation.Block, YouTubePickerPolicy.classify(url))

    @Test
    fun videoPagesBecomeSelections() {
        assertPick("https://m.youtube.com/watch?v=$id")
        assertPick("https://m.youtube.com/watch?v=$id&pp=ygUM57ea5b2i5Luj5pWw")
        assertPick("https://www.youtube.com/watch?app=m&v=$id#t=10")
        assertPick("https://m.youtube.com/shorts/$id")
        assertPick("https://m.youtube.com/live/$id?feature=share")
        assertPick("https://youtu.be/$id?si=abc")
    }

    @Test
    fun searchChannelAndPlaylistPagesCanBeBrowsed() {
        assertBrowse(YouTubePickerPolicy.HOME_URL)
        assertBrowse("https://m.youtube.com")
        assertBrowse("https://m.youtube.com/#searching")
        assertBrowse("https://m.youtube.com/results?search_query=%E7%B7%9A%E5%BD%A2%E4%BB%A3%E6%95%B0")
        assertBrowse("https://m.youtube.com/results?search_query=a|b c")
        assertBrowse("https://m.youtube.com/@yobinori/videos")
        assertBrowse("https://m.youtube.com/playlist?list=PLDJfzGjtVLHnc1vTpBaCNKMUl6HauQv1a")
        assertBrowse("https://consent.youtube.com/m?continue=https://m.youtube.com/")
    }

    @Test
    fun everythingElseIsBlocked() {
        assertBlock(null)
        assertBlock("about:blank")
        assertBlock("http://m.youtube.com/")
        assertBlock("https://m.youtube.com/watch")
        assertBlock("https://m.youtube.com/watch?v=short")
        assertBlock("https://m.youtube.com/shorts/")
        assertBlock("https://m.youtube.com/signin?next=%2F")
        assertBlock("https://m.youtube.com/redirect?q=https%3A%2F%2Fexample.com")
        assertBlock("https://accounts.google.com/ServiceLogin")
        assertBlock("https://example.com/watch?v=$id")
        assertBlock("https://m.youtube.com.example.com/")
        assertBlock("https://m.youtube.com@example.com/")
        assertBlock("intent://m.youtube.com/#Intent;scheme=vnd.youtube;end")
    }

    @Test
    fun scriptContainsOnlyValidIdsAndHidesShortsOnDemand() {
        val script = YouTubePickerScriptBuilder.buildInstallScript(
            hideShorts = true,
            pickedIds = listOf(id, "\"];alert(1);//")
        )
        assertTrue(script.contains("var ids = [\"$id\"];"))
        assertFalse(script.contains("alert"))
        assertTrue(script.contains("ytm-reel-shelf-renderer"))
        assertFalse(
            YouTubePickerScriptBuilder.buildInstallScript(hideShorts = false, pickedIds = emptyList())
                .contains("ytm-reel-shelf-renderer")
        )
        assertTrue(YouTubePickerScriptBuilder.buildSetPickedScript(listOf(id)).contains("setPicked([\"$id\"])"))
    }
}
