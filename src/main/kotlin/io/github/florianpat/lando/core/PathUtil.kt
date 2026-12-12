package io.github.florianpat.lando.core

/**
 * Path handling for host paths of either platform, independent of the OS the
 * code runs on, so Windows paths are testable anywhere.
 */
object PathUtil {
    private val windowsDrive = Regex("^[a-zA-Z]:[\\\\/]")

    fun isWindows(path: String): Boolean = windowsDrive.containsMatchIn(path)

    /**
     * Turns a bind mount source as Docker reports it into a host path. Docker
     * Desktop prefixes macOS paths with /host_mnt and shows Windows drives as
     * /run/desktop/mnt/host/<drive>/.
     */
    fun normalizeMountSource(source: String): String {
        if (source.startsWith("/host_mnt/")) return source.removePrefix("/host_mnt")
        val windows = Regex("^/run/desktop/mnt/host/([a-zA-Z])(/.*)?$").find(source)
        if (windows != null) {
            return windows.groupValues[1].lowercase() + ":" + windows.groupValues[2].ifEmpty { "/" }.replace('/', '\\')
        }
        return source
    }

    private fun segments(path: String): List<String> = path.split('/', '\\').filter { it.isNotEmpty() }

    /** A comparable form: forward slashes, no trailing slash, case-folded on Windows */
    fun key(path: String): String {
        val joined = (if (path.startsWith("/")) "/" else "") + segments(path).joinToString("/")
        return if (isWindows(path)) joined.lowercase() else joined
    }

    fun isWithin(child: String, parent: String): Boolean {
        if (isWindows(child) != isWindows(parent)) return false
        val c = key(child)
        val p = key(parent)
        return c == p || c.startsWith(p.trimEnd('/') + "/")
    }

    /** The part of [child] below [parent], with the separator of [parent]'s platform; empty when equal */
    fun relative(parent: String, child: String): String {
        val skip = segments(parent).size
        val separator = if (isWindows(parent)) "\\" else "/"
        return segments(child).drop(skip).joinToString(separator)
    }

    fun join(base: String, relative: String): String {
        if (relative.isEmpty()) return base
        val separator = if (isWindows(base)) "\\" else "/"
        return base.trimEnd('/', '\\') + separator + relative
    }
}
