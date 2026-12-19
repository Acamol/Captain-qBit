package dev.yashgarg.qbit.validation

class LinkValidator : TextValidator {
    override fun isValid(text: String): Boolean {
        return text.startsWith("http://") ||
            text.startsWith("https://") ||
            (text.startsWith("magnet:?") &&
                text.substringAfter('?').split('&').any { it.startsWith("xt=urn:") }) ||
            text.startsWith("bc://bt/")
    }
}
