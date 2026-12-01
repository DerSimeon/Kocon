package lol.simeon.kocon

import kotlinx.serialization.Serializable
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ReloadTest {
    @Serializable
    data class Server(val token: String, val port: Int = 25565)

    @TempDir
    lateinit var dir: Path

    private val file get() = dir.resolve("config.conf")

    private fun loaded(): KoconConfig<Server> {
        file.writeText("token = t\nport = 8\n")
        return useConfig { path = file }
    }

    /** Reload must throw, keep the value, and neither rewrite nor back up the broken file. */
    private fun assertReloadRejects(text: String): String {
        val config = loaded()
        file.writeText(text)
        val e = assertFailsWith<KoconException> { config.reload() }
        assertEquals(Server("t", 8), config.value)
        assertEquals(text, file.readText())
        assertFalse(dir.resolve("config.conf.bak").exists())
        return e.message.orEmpty()
    }

    @Test
    fun `syntax error keeps the old value`() {
        assertContains(assertReloadRejects("token = t\nport = {"), "line 2")
    }

    @Test
    fun `wrong type keeps the old value`() {
        assertContains(assertReloadRejects("token = t\nport = abc\n"), "port")
    }

    @Test
    fun `missing required key keeps the old value`() {
        // port is present so only the required key is at fault.
        assertContains(assertReloadRejects("port = 1\n"), "token")
    }

    @Test
    fun `unreadable file keeps the old value`() {
        val config = loaded()
        file.deleteExisting()
        file.createDirectory()
        val e = assertFailsWith<KoconException> { config.reload() }
        assertIs<IOException>(e.cause)
        assertEquals(Server("t", 8), config.value)
        assertTrue(file.isDirectory())
        assertFalse(dir.resolve("config.conf.bak").exists())
    }
}
