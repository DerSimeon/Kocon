package lol.simeon.kocon

import kotlinx.serialization.Serializable
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.io.path.createDirectory
import kotlin.io.path.exists
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnknownKeysTest {
    @Serializable
    data class Server(val port: Int = 25565, val motd: String = "hi")

    @Serializable
    data class Item(val name: String = "x")

    @Serializable
    sealed interface Mode {
        @Serializable
        data class Timed(val seconds: Int = 1) : Mode
    }

    @JvmInline
    @Serializable
    value class Wrapped(val item: Item)

    @Serializable
    data class Deep(
        val server: Server = Server(),
        val items: List<Item> = emptyList(),
        val byName: Map<String, Item> = emptyMap(),
        val counts: Map<String, Int> = emptyMap(),
        val grid: List<List<Item>> = emptyList(),
        val spare: Item? = null,
        val mode: Mode? = null,
        val wrapped: Wrapped = Wrapped(Item()),
    )

    @TempDir
    lateinit var dir: Path

    private val file get() = dir.resolve("config.conf")
    private val bak get() = dir.resolve("config.conf.bak")
    private val seen = mutableListOf<UnknownKey>()

    private inline fun <reified T> load(crossinline more: KoconOptions.() -> Unit = {}): KoconConfig<T> =
        useConfig {
            path = file
            onUnknownKey = { seen += it }
            more()
        }

    @Test
    fun `merge rewrite backs up the old file byte for byte`() {
        file.writeText("# mine\r\nport = 1\r\nold = ü\r\n")
        val before = file.readBytes()
        load<Server>()
        assertContentEquals(before, bak.readBytes())
        assertFalse("old" in file.readText())
    }

    @Test
    fun `save backs up the current file and replaces an older backup`() {
        file.writeText("port = 1\nmotd = a\n")
        bak.writeText("stale")
        val config = load<Server>()
        assertEquals("stale", bak.readText())
        config.value = Server(2, "b")
        config.save()
        assertEquals("port = 1\nmotd = a\n", bak.readText())
    }

    @Test
    fun `first creation makes no backup`() {
        load<Server>()
        assertFalse(bak.exists())
    }

    @Test
    fun `backup = false makes no backup on merge or save`() {
        file.writeText("port = 1\n")
        load<Server> { backup = false }.save()
        assertFalse(bak.exists())
    }

    @Test
    fun `failing backup on merge leaves the original untouched`() {
        file.writeText("port = 1\nold = true\n")
        bak.createDirectory().resolve("keep").writeText("x")
        val e = assertFailsWith<KoconException> { load<Server>() }
        assertContains(e.message.orEmpty(), "config.conf.bak")
        assertEquals("port = 1\nold = true\n", file.readText())
        assertEquals(emptyList(), seen)
    }

    @Test
    fun `failing backup on save leaves the original untouched`() {
        file.writeText("port = 1\nmotd = a\nold = true\n")
        val config = load<Server>()
        bak.createDirectory().resolve("keep").writeText("x")
        seen.clear()
        assertFailsWith<KoconException> { config.save() }
        assertEquals("port = 1\nmotd = a\nold = true\n", file.readText())
        assertEquals(emptyList(), seen)
    }

    @Test
    fun `backup keeps the original's POSIX permissions`() {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"), "no POSIX permissions here")
        file.writeText("port = 1\n")
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"))
        load<Server>()
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(bak)))
    }

    @Test
    fun `unknown top-level, nested and list-item keys are reported with path and value`() {
        file.writeText(
            """
            extra = 1.5
            server { port = 1, region = "north east" }
            items = [{ name = a }, { name = b }, { name = c, weight = 007 }]
            grid = [[{ name = a, z = null }]]
            spare { name = s, obj { a = 1, b = [x, "y"] }, list = [] }
            """.trimIndent(),
        )
        load<Deep> { withDefault = false }
        assertEquals(
            mapOf(
                "extra" to "1.5",
                "server.region" to "north east",
                "items[2].weight" to "007",
                "grid[0][0].z" to "null",
                "spare.obj" to "{ a = 1, b = [x, \"y\"] }",
                "spare.list" to "[]",
            ),
            seen.associate { it.path to it.value },
        )
        assertEquals(6, seen.size)
    }

    @Test
    fun `map keys are known but their class values are checked`() {
        file.writeText("byName { any { name = a, bad = 1 }, other { name = b } }\ncounts { whatever = 2 }\n")
        load<Deep> { withDefault = false }
        assertEquals(listOf(UnknownKey("byName.any.bad", "1", dropped = false)), seen)
    }

    @Test
    fun `sealed and value classes are checked against their real shape`() {
        file.writeText(
            "mode { type = \"${Mode.Timed.serializer().descriptor.serialName}\", value { seconds = 2, bad = 1 } }\n" +
                "wrapped { name = w, worse = 2 }\n",
        )
        load<Deep> { withDefault = false }
        assertEquals(listOf("mode.value.bad", "wrapped.worse"), seen.map { it.path })
    }

    @Test
    fun `long object values are shortened`() {
        file.writeText("extra { text = \"${"a".repeat(200)}\" }\n")
        load<Server> { withDefault = false }
        val value = seen.single().value
        assertEquals(80, value.length)
        assertTrue(value.endsWith("..."))
    }

    @Test
    fun `without a rewrite keys are not dropped until save`() {
        file.writeText("port = 1\nmotd = a\nold = true\n")
        val config = load<Server>()
        assertEquals(listOf(UnknownKey("old", "true", dropped = false)), seen)
        seen.clear()
        config.save()
        assertEquals(listOf(UnknownKey("old", "true", dropped = true)), seen)
        seen.clear()
        config.save()
        assertEquals(emptyList(), seen)
    }

    @Test
    fun `a merge rewrite reports keys as dropped and save does not repeat them`() {
        file.writeText("port = 1\nold = true\n")
        val config = load<Server>()
        assertEquals(listOf(UnknownKey("old", "true", dropped = true)), seen)
        seen.clear()
        config.save()
        assertEquals(emptyList(), seen)
    }

    @Test
    fun `every load reports again`() {
        file.writeText("port = 1\nmotd = a\nold = true\n")
        load<Server>().reload()
        assertEquals(2, seen.size)
    }

    @Test
    fun `default handler warns on the kocon logger with file and backup`() {
        val records = mutableListOf<LogRecord>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                records += record
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        val logger = Logger.getLogger("kocon")
        logger.addHandler(handler)
        logger.useParentHandlers = false
        try {
            file.writeText("port = 1\nmotd = a\nold = {x}\n".replace("{x}", "1.5"))
            useConfig<Server> { path = file }.save()
        } finally {
            logger.removeHandler(handler)
            logger.useParentHandlers = true
        }
        assertEquals(listOf(Level.WARNING, Level.WARNING), records.map { it.level })
        assertEquals(
            "Unknown key 'old' (value: 1.5) in $file, removed on the next rewrite",
            records[0].message,
        )
        assertEquals(
            "Unknown key 'old' (value: 1.5) in $file, dropped on rewrite (copy kept: $file.dropped-*.bak)",
            records[1].message,
        )
    }

    @Test
    fun `default handler names no backup when backups are off`() {
        val records = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                records += record.message
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        val logger = Logger.getLogger("kocon")
        logger.addHandler(handler)
        logger.useParentHandlers = false
        try {
            file.writeText("old = 1\n")
            useConfig<Server> { path = file; backup = false }
        } finally {
            logger.removeHandler(handler)
            logger.useParentHandlers = true
        }
        assertEquals(listOf("Unknown key 'old' (value: 1) in $file, dropped on rewrite"), records)
    }
}
