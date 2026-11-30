package dev.yashgarg.qbit.ui.search

import qbittorrent.models.SearchResult

data class SearchResultFilter(
    val text: String = "",
    val namesOnly: Boolean = false,
    val minSeeders: Int? = null,
    val maxSeeders: Int? = null,
    val minSize: Long? = null,
    val maxSize: Long? = null,
)

fun List<SearchResult>.filterResults(
    filter: SearchResultFilter,
    searchQuery: String,
): List<SearchResult> {
    val query = searchQuery.trim()
    val quotedQuery = query.length > 2 && query.startsWith('"') && query.endsWith('"')
    val words =
        if (quotedQuery) listOf(query.substring(1, query.length - 1))
        else query.split(' ').filter { it.isNotEmpty() }
    val patterns =
        filter.text
            .split(' ')
            .filter { it.isNotEmpty() }
            .mapNotNull { term ->
                val excluded = term.startsWith('-')
                val value = term.removePrefix("-").removePrefix("+")
                if (value.isEmpty()) return@mapNotNull null
                val regex =
                    value
                        .map {
                            when (it) {
                                '*' -> ".*"
                                '?' -> "."
                                else -> Regex.escape(it.toString())
                            }
                        }
                        .joinToString("")
                excluded to Regex(regex, RegexOption.IGNORE_CASE)
            }
    return filter { result ->
        (!filter.namesOnly ||
            words.all { word ->
                val excluded = !quotedQuery && word.startsWith('-')
                val term = if (quotedQuery) word else word.removePrefix("-").removePrefix("+")
                term.isEmpty() || result.fileName.contains(term, ignoreCase = true) != excluded
            }) &&
            patterns.all { (excluded, pattern) ->
                pattern.containsMatchIn(result.fileName) != excluded
            } &&
            (filter.minSeeders == null || result.nbSeeders >= filter.minSeeders) &&
            (filter.maxSeeders == null || result.nbSeeders <= filter.maxSeeders) &&
            (filter.minSize == null || result.fileSize >= filter.minSize) &&
            (filter.maxSize == null || result.fileSize <= filter.maxSize)
    }
}
