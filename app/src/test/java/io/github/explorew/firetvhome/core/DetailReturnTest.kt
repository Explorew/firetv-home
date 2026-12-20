package io.github.explorew.firetvhome.core

import io.github.explorew.firetvhome.emby.EmbyClient
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class DetailReturnTest {
    private val position = BrowsePosition("film-125", index = 125, first = 30)
    private val saved = DetailReturn(position, "account", 11, "IMDB/DRAMA")

    @Test fun onlyRestoresOnTheSameBootAccountAndList() {
        val text = EmbyClient.json.encodeToString(saved)
        assertTrue(text.toByteArray().size < 256)
        val copy = EmbyClient.json.decodeFromString(DetailReturn.serializer(), text)
        assertEquals(position, copy.restore("account", 11, "IMDB/DRAMA"))
        assertNull(copy.restore("someone", 11, "IMDB/DRAMA"))
        assertNull(copy.restore("account", 12, "IMDB/DRAMA"))
        assertNull(copy.restore("account", 11, "IMDB/MOVIES"))
        assertNull(copy.copy(boot = -1).restore("account", -1, "IMDB/DRAMA"))
        assertNull(copy.copy(position = position.copy(index = -1)).restore("account", 11, "IMDB/DRAMA"))
    }

    @Test fun restoreByIdThenClampEvenOnShortFinalRows() {
        val ids = List(141) { "film-$it" }
        assertEquals(125, position.resolve(ids))
        assertEquals(30, position.gridTop(125, ids.size))
        val moved = position.resolve(ids.reversed())
        assertEquals(15, moved)
        assertEquals(3, position.gridTop(moved, ids.size))
        assertEquals(8, position.resolve(ids.take(9)))
        assertEquals(1, position.gridTop(8, 9))
        assertEquals(-1, position.resolve(emptyList()))
    }

    @Test fun homeRowRestoresIndependentlyOfDiscoverySelection() {
        val card = BrowsePosition("movie", index = 19, first = 15, row = "continue", offset = 25)
        val home = saved.copy(position = card)
        assertEquals(card, home.restore("account", 11, "DOUBAN/MOVIES"))
        assertNull(home.copy(position = card.copy(first = 35)).restore("account", 11, null))
    }
}
