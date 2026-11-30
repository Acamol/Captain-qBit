package dev.yashgarg.qbit.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import qbittorrent.models.SearchResult

class SearchResultFilterTest {
    private val results =
        listOf(
            SearchResult(fileName = "Movie 1080p", fileUrl = "a", fileSize = 100, nbSeeders = 10),
            SearchResult(fileName = "movie 720p", fileUrl = "b", fileSize = 50, nbSeeders = 2),
            SearchResult(fileName = "Other", fileUrl = "c"),
        )

    @Test
    fun `blank filters preserve results including unknown values`() {
        assertEquals(results, results.filterResults(SearchResultFilter(), "movie"))
    }

    @Test
    fun `inclusive bounds combine and unknown values obey minimum and maximum`() {
        val filter =
            SearchResultFilter(minSeeders = 2, maxSeeders = 10, minSize = 50, maxSize = 100)
        assertEquals(results.take(2), results.filterResults(filter, ""))
        assertEquals(
            results,
            results.filterResults(SearchResultFilter(maxSeeders = 10, maxSize = 100), ""),
        )
        assertEquals(results.take(2), results.filterResults(SearchResultFilter(minSeeders = 1), ""))
    }

    @Test
    fun `text filter matches case insensitive names and wildcards`() {
        assertEquals(
            listOf(results.first()),
            results.filterResults(SearchResultFilter(text = "MOVIE*1080?"), ""),
        )
        assertEquals(
            listOf(results.first()),
            results.filterResults(SearchResultFilter(text = "movie -720p"), ""),
        )
        assertEquals(
            listOf(results.first()),
            results.filterResults(SearchResultFilter(text = "1080p movie"), ""),
        )
    }

    @Test
    fun `names only uses original query terms or quoted phrase`() {
        val filter = SearchResultFilter(namesOnly = true)
        assertEquals(results.take(2), results.filterResults(filter, "movie"))
        assertEquals(listOf(results.first()), results.filterResults(filter, "1080p movie"))
        assertEquals(listOf(results.first()), results.filterResults(filter, "movie -720p"))
        assertEquals(emptyList<SearchResult>(), results.filterResults(filter, "\"1080p movie\""))
        assertEquals(listOf(results.first()), results.filterResults(filter, "\"Movie 1080p\""))
    }

    @Test
    fun `size limits accept decimals and reject invalid or overflowing values`() {
        assertEquals(1536L, sizeInBytes("1,5", SizeUnit.KiB))
        assertEquals(102L, sizeInBytes("0.1", SizeUnit.KiB))
        assertNull(sizeInBytes("-1", SizeUnit.GiB))
        assertNull(sizeInBytes("invalid", SizeUnit.MiB))
        assertNull(sizeInBytes("9", SizeUnit.EiB))
    }
}
