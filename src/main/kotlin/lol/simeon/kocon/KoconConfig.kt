package lol.simeon.kocon

import kotlinx.serialization.KSerializer
import lol.simeon.kocon.io.backUp
import lol.simeon.kocon.io.keepCopy
import lol.simeon.kocon.io.writeAtomically
import lol.simeon.kocon.mapping.findUnknownKeys
import lol.simeon.kocon.parse.HoconParser
import lol.simeon.kocon.render.renderHocon
import lol.simeon.kocon.tree.HoconValue.HoconObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KProperty

/** A loaded config file. Also a read-only property delegate yielding [value]. */
class KoconConfig<T> internal constructor(private val serializer: KSerializer<T>, options: KoconOptions) {
    private val path = options.requirePath()
    private val commentStyle = options.commentStyle
    private val withDefault = options.withDefault
    private val backup = options.backup
    private val onUnknownKey = options.onUnknownKey

    /** Unknown keys of the last load that are still in the file. Declared before [value], whose load sets it. */
    @Volatile
    private var pending = emptyList<UnknownKey>()

    /** The current config; assigning it does not write the file, call [save] for that. */
    @Volatile
    var value: T = load()

    /** Re-reads the file, applying the same create and merge rules as the first load. */
    fun reload() {
        value = load()
    }

    /** Writes [value] to the file, backing it up first and reporting the unknown keys this removes. */
    fun save() {
        write(value)
        val removed = pending
        pending = emptyList()
        report(removed, dropped = true)
    }

    operator fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    private fun load(): T {
        if (Files.notExists(path)) {
            if (!withDefault) throw KoconException("Config file $path does not exist")
            return decodeFromTree(serializer, HoconObject(emptyMap())).also {
                write(it)
                pending = emptyList()
            }
        }
        val text = read { Files.readString(it, Charsets.UTF_8) }
        val tree = HoconParser.parse(text)
        val loaded = decodeFromTree(serializer, tree)
        val unknown = findUnknownKeys(serializer.descriptor, tree)
        val rewrite = withDefault && hasMissingKeys(encodeToTree(serializer, loaded), tree)
        if (rewrite) write(loaded)
        pending = if (rewrite) emptyList() else unknown
        report(unknown, dropped = rewrite)
        return loaded
    }

    private fun report(keys: List<UnknownKey>, dropped: Boolean) =
        keys.forEach { onUnknownKey(it.copy(dropped = dropped)) }

    private fun <R> read(action: (Path) -> R): R =
        try {
            action(path)
        } catch (e: IOException) {
            throw KoconException("Could not read config file $path: ${e.message}", e)
        }

    /** Writes [value], leaving the file and its backup alone when it already holds exactly that. */
    private fun write(value: T) {
        val text = renderHocon(encodeToTree(serializer, value), commentStyle)
        // Not exists(): when existence cannot be determined, read and fail rather than overwrite blindly.
        if (!Files.notExists(path)) {
            val current = read(Files::readAllBytes)
            if (current.contentEquals(text.toByteArray())) return
            if (backup) {
                if (wouldLoseData(current)) keepCopy(path, current)
                backUp(path, current)
            }
        }
        writeAtomically(path, text)
    }

    /** True when a rewrite cannot carry [content] over: it has unknown keys or does not load at all. */
    private fun wouldLoseData(content: ByteArray): Boolean =
        runCatching {
            val tree = HoconParser.parse(content.decodeToString(throwOnInvalidSequence = true))
            decodeFromTree(serializer, tree)
            findUnknownKeys(serializer.descriptor, tree).isNotEmpty()
        }.getOrDefault(true)
}

/** True when a key path of [expected] is absent from [actual]; only object keys are compared, list items are values. */
private fun hasMissingKeys(expected: HoconObject, actual: HoconObject): Boolean =
    expected.entries.any { (key, value) ->
        val present = actual.entries[key]
        present == null || value is HoconObject && present is HoconObject && hasMissingKeys(value, present)
    }
