package dev.yashgarg.qbit.ui.server

import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.get
import com.github.michaelbull.result.onErr
import dev.yashgarg.qbit.data.QbitRepository
import qbittorrent.QBittorrentException

internal class PathSuggestionsUnsupported : IllegalStateException()

internal suspend fun findPathSuggestions(
    repository: QbitRepository,
    path: String,
): Result<List<String>, Throwable> = runSuspendCatching {
    if (path.isBlank()) {
        val result = repository.getDefaultSavePath().onErr { throw it }
        return@runSuspendCatching listOfNotNull(result.get()?.takeIf { it.isNotBlank() })
    }

    val versionResult = repository.getVersion().onErr { throw it }
    val major =
        versionResult.get()?.trim()?.removePrefix("v")?.substringBefore('.')?.toIntOrNull()
            ?: throw IllegalStateException("Cannot determine qBittorrent version")
    if (major < 5) throw PathSuggestionsUnsupported()

    suspend fun directories(directory: String): List<String> {
        val result = repository.getDirectoryContent(directory)
        result.onErr {
            val status = (it as? QBittorrentException)?.response?.status?.value
            if (status == 400 || status == 404) return emptyList()
            throw it
        }
        return checkNotNull(result.get())
    }

    val separator = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))
    val parent =
        if (separator >= 0 && !path.endsWith('/') && !path.endsWith('\\'))
            path.substring(0, separator + 1)
        else null
    val candidates = directories(path) + (parent?.let { directories(it) } ?: emptyList())
    val normalizedPath = path.replace('\\', '/')
    candidates
        .asSequence()
        .filter {
            val normalized = it.replace('\\', '/')
            normalized.startsWith(normalizedPath, ignoreCase = true) &&
                !normalized.equals(normalizedPath, ignoreCase = true)
        }
        .distinct()
        .sortedWith(String.CASE_INSENSITIVE_ORDER)
        .take(100)
        .toList()
}
