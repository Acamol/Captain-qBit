package dev.yashgarg.qbit.utils

import dev.yashgarg.qbit.validation.LinkValidator

private val sharedLinkPattern = Regex("""(?:https?://|magnet:\?|bc://bt/)[^\s<>"]+""")

internal fun extractSharedTorrentLink(text: CharSequence?): String? {
    val validator = LinkValidator()
    return text?.let {
        sharedLinkPattern.findAll(it).map { match -> match.value }.firstOrNull(validator::isValid)
    }
}
