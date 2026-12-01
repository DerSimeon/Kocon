package lol.simeon.kocon.io

import lol.simeon.kocon.KoconException
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermission.OWNER_WRITE
import java.nio.file.attribute.PosixFilePermissions.fromString

/** Where [backUp] puts the copy of [file]: `<file>.bak` beside it. */
internal fun backupPath(file: Path): Path = file.resolveSibling("${file.fileName}.bak")

/** Atomically writes [content], the bytes of [file], to [backupPath], replacing an older backup. */
internal fun backUp(file: Path, content: ByteArray) =
    replaceAtomically(backupPath(file), modeSource = file) { Files.write(it, content) }

/**
 * Atomically writes [content], the bytes of [file], to the first free `<file>.dropped-N.bak`. An
 * existing copy is never overwritten, and content that is already kept is not copied again.
 */
internal fun keepCopy(file: Path, content: ByteArray) {
    fun numbered(number: Int) = file.resolveSibling("${file.fileName}.dropped-$number.bak")
    var number = 1
    var copy = numbered(number)
    while (Files.exists(copy)) {
        if (runCatching { Files.readAllBytes(copy).contentEquals(content) }.getOrDefault(false)) return
        copy = numbered(++number)
    }
    replaceAtomically(copy, modeSource = file) { Files.write(it, content) }
}

/** Writes [text] as UTF-8 to [target], see [replaceAtomically]. */
internal fun writeAtomically(target: Path, text: String) =
    replaceAtomically(target, modeSource = target) { Files.writeString(it, text, Charsets.UTF_8) }

/**
 * Lets [fill] write a temp file beside [target] and moves it into place, so a crash never leaves a
 * truncated file. An existing symlink is followed; failures become [KoconException]. On POSIX the
 * result takes the mode of [modeSource], kept writable by the owner so it can be replaced again.
 */
private fun replaceAtomically(target: Path, modeSource: Path, fill: (Path) -> Unit) {
    try {
        val exists = Files.exists(target)
        val real = if (exists) target.toRealPath() else target.toAbsolutePath()
        // POSIX rename would silently replace a read-only file.
        if (exists && !Files.isWritable(real)) {
            throw AccessDeniedException(real.toString(), null, "not writable")
        }
        val dir = Files.createDirectories(real.parent)
        val temp = Files.createTempFile(dir, real.fileName.toString(), ".tmp")
        try {
            // createTempFile is 0600 on POSIX; keep the target's mode, or the usual 0644 for a new file.
            if (Files.getFileStore(temp).supportsFileAttributeView("posix")) {
                val perms = if (Files.exists(modeSource)) {
                    Files.getPosixFilePermissions(modeSource)
                } else {
                    fromString("rw-r--r--")
                }
                Files.setPosixFilePermissions(temp, perms + OWNER_WRITE)
            }
            fill(temp)
            try {
                Files.move(temp, real, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, real, REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    } catch (e: IOException) {
        throw KoconException("Could not write config file $target: ${e.message}", e)
    }
}
