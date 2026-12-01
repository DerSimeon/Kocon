package lol.simeon.kocon

import kotlinx.serialization.Serializable
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DroppedCopyTest {
    @Serializable
    data class Server(val port: Int = 25565, val motd: String = "hi")

    @TempDir
    lateinit var dir: Path

    private val file get() = dir.resolve("config.conf")
    private val bak get() = dir.resolve("config.conf.bak")

    private fun copy(n: Int) = dir.resolve("config.conf.dropped-$n.bak")

    private fun load(keepBackup: Boolean = true): KoconConfig<Server> =
        useConfig {
            path = file
            backup = keepBackup
            onUnknownKey = {}
        }

    private fun KoconConfig<Server>.saveWithPort(port: Int) {
        value = value.copy(port = port)
        save()
    }

    @Test
    fun `later saves never lose the file that had the dropped keys`() {
        file.writeText("port = 1\nold = true\n")
        val config = load()
        config.saveWithPort(2)
        config.saveWithPort(3)
        assertEquals("port = 1\nold = true\n", copy(1).readText())
        assertFalse("old" in bak.readText())
        assertFalse(copy(2).exists())
    }

    @Test
    fun `every rewrite that would lose keys gets its own copy`() {
        file.writeText("port = 1\nfirst = 1\n")
        val config = load()
        // Added by hand after the load, so never reported, but still kept.
        file.writeText("port = 1\nmotd = a\nsecond = 2\n")
        config.saveWithPort(2)
        assertEquals("port = 1\nfirst = 1\n", copy(1).readText())
        assertEquals("port = 1\nmotd = a\nsecond = 2\n", copy(2).readText())
    }

    @Test
    fun `the same content is copied only once`() {
        file.writeText("port = 1\nold = true\n")
        load()
        file.writeText("port = 1\nold = true\n")
        load()
        assertFalse(copy(2).exists())
    }

    @Test
    fun `a file that cannot be loaded is copied before save overwrites it`() {
        val config = load()
        for ((n, broken) in listOf("port = {", "port = abc\n", "port { nested = 1 }\n").withIndex()) {
            file.writeText(broken)
            config.save()
            assertEquals(broken, copy(n + 1).readText())
        }
        val invalidUtf8 = byteArrayOf(0xC3.toByte(), 0x28)
        file.writeBytes(invalidUtf8)
        config.save()
        assertContentEquals(invalidUtf8, copy(4).readBytes())
    }

    @Test
    fun `no copy when nothing would be lost`() {
        file.writeText("# comment\nport = 1\n")
        load().saveWithPort(2)
        assertEquals(listOf(file, bak), dir.listDirectoryEntries().sorted())
    }

    @Test
    fun `saving identical content leaves the file and the backup alone`() {
        file.writeText("port = 1\n")
        val config = load()
        val modified = file.toFile().lastModified()
        file.toFile().setLastModified(modified - 60_000)
        val before = file.toFile().lastModified()
        config.save()
        assertEquals("port = 1\n", bak.readText())
        assertEquals(before, file.toFile().lastModified())
    }

    @Test
    fun `backup = false keeps no copies`() {
        file.writeText("port = 1\nold = true\n")
        load(keepBackup = false).saveWithPort(2)
        assertEquals(listOf(file), dir.listDirectoryEntries())
    }

    @Test
    fun `a directory in the way of a copy name is skipped`() {
        copy(1).createDirectory()
        file.writeText("port = 1\nold = true\n")
        load()
        assertEquals("port = 1\nold = true\n", copy(2).readText())
    }
}
