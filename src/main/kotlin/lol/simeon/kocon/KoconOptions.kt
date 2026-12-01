package lol.simeon.kocon

import java.lang.System.Logger.Level.WARNING
import java.nio.file.Path

/** Options for [useConfig]; only [path] is required. */
class KoconOptions {
    /** The config file. */
    lateinit var path: Path

    /** Prefix for `@Comment` lines in written files. */
    var commentStyle: CommentStyle = CommentStyle.Hashtag

    /** Create a missing file and fill in missing keys from the class defaults, writing the result back. */
    var withDefault: Boolean = true

    /**
     * Copy an existing file to `<file>.bak` before it is rewritten, replacing an older backup. A file
     * with unknown keys, or one that does not load, is also kept as `<file>.dropped-N.bak` for good.
     */
    var backup: Boolean = true

    /**
     * Called for every key the class does not declare, on each load, and again by [KoconConfig.save]
     * for keys it removes. The default logs a warning, including the raw value, to the `kocon` logger.
     */
    var onUnknownKey: (UnknownKey) -> Unit = ::logUnknownKey

    internal fun requirePath(): Path =
        if (::path.isInitialized) path else throw KoconException("useConfig requires a path")

    private fun logUnknownKey(key: UnknownKey) {
        val outcome = when {
            !key.dropped -> "removed on the next rewrite"
            // A plain string: '*' is not a legal path character on Windows.
            backup -> "dropped on rewrite (copy kept: $path.dropped-*.bak)"
            else -> "dropped on rewrite"
        }
        System.getLogger("kocon").log(WARNING, "Unknown key '${key.path}' (value: ${key.value}) in $path, $outcome")
    }
}
