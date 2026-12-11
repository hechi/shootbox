// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.storage

import app.shootbox.application.ObjectStorage
import app.shootbox.application.StoredBlob
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Files below one root directory. Keys are validated before they touch the disk: only plain path segments are
 * accepted, so `..`, absolute paths, backslashes and odd characters cannot leave the root. Symlinks are not followed
 * out of it either.
 */
class LocalStorage(
    root: Path,
) : ObjectStorage {
    private val root: Path = root.toAbsolutePath().normalize().also { Files.createDirectories(it) }
    private val tmp: Path = this.root.resolve(".tmp").also { Files.createDirectories(it) }
    private val realRoot: Path = this.root.toRealPath()

    /** A scratch directory on the same file system, for tools that need real files. */
    fun newWorkDir(): Path = Files.createTempDirectory(tmp, "work")

    /** The file for [key]. Throws [IllegalArgumentException] for keys that are not safe. */
    fun path(key: String): Path {
        require(KEY.matches(key) && key.length <= MAX_KEY) { "invalid storage key" }
        val target = root.resolve(key).normalize()
        require(target.startsWith(root) && target != root) { "invalid storage key" }
        // Resolve the nearest existing ancestor to catch a symlink that points out of the root.
        var existing: Path? = target
        while (existing != null && !Files.exists(existing)) existing = existing.parent
        require(existing != null && existing.toRealPath().startsWith(realRoot)) { "invalid storage key" }
        return target
    }

    override fun write(
        key: String,
        input: InputStream,
        maxBytes: Long,
    ): StoredBlob {
        val dest = path(key)
        val file = Files.createTempFile(tmp, "w", ".part")
        try {
            val blob = Files.newOutputStream(file).use { copyLimited(input, it, maxBytes) }
            move(file, dest)
            return blob
        } finally {
            Files.deleteIfExists(file)
        }
    }

    override fun concat(
        partKeys: List<String>,
        destKey: String,
    ): StoredBlob {
        val dest = path(destKey)
        val sources = partKeys.map(::path)
        val file = Files.createTempFile(tmp, "c", ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            Files.newOutputStream(file).use { out ->
                for (src in sources) size += appendTo(out, src, digest)
            }
            move(file, dest)
            return StoredBlob(size, digest.digest().toHex())
        } finally {
            Files.deleteIfExists(file)
        }
    }

    private fun appendTo(
        out: java.io.OutputStream,
        src: Path,
        digest: MessageDigest,
    ): Long {
        val buf = ByteArray(BUFFER)
        var size = 0L
        Files.newInputStream(src).use { input ->
            var n = input.read(buf)
            while (n >= 0) {
                out.write(buf, 0, n)
                digest.update(buf, 0, n)
                size += n
                n = input.read(buf)
            }
        }
        return size
    }

    override fun open(key: String): InputStream = Files.newInputStream(path(key))

    override fun open(
        key: String,
        offset: Long,
    ): InputStream {
        val input = Files.newInputStream(path(key))
        var left = offset
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped <= 0) break
            left -= skipped
        }
        return input
    }

    override fun size(key: String): Long = Files.size(path(key))

    override fun head(
        key: String,
        count: Int,
    ): ByteArray = Files.newInputStream(path(key)).use { it.readNBytes(count) }

    override fun delete(key: String) {
        Files.deleteIfExists(path(key))
    }

    override fun deletePrefix(prefix: String) {
        val dir = path(prefix)
        if (!Files.exists(dir)) return
        if (Files.isDirectory(dir)) {
            Files.walk(dir).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        } else {
            Files.deleteIfExists(dir)
        }
    }

    private fun move(
        from: Path,
        to: Path,
    ) {
        Files.createDirectories(to.parent)
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun copyLimited(
        input: InputStream,
        out: java.io.OutputStream,
        max: Long,
    ): StoredBlob {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(BUFFER)
        var size = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            size += n
            if (size > max) throw ObjectStorage.TooLarge()
            out.write(buf, 0, n)
            digest.update(buf, 0, n)
        }
        return StoredBlob(size, digest.digest().toHex())
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    private companion object {
        val KEY = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*(/[A-Za-z0-9][A-Za-z0-9._-]*)*$")
        const val MAX_KEY = 512
        const val BUFFER = 64 * 1024
    }
}
