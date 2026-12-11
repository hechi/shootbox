// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.storage

import app.shootbox.application.ObjectStorage
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

class LocalStorageTest {
    @TempDir
    lateinit var dir: Path

    private val root get() = dir.resolve("files")
    private val storage by lazy { LocalStorage(root) }

    private fun sha(b: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun `write returns size and sha256 and the bytes can be read back`() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val blob = storage.write("originals/a/b/1", data.inputStream(), Long.MAX_VALUE)
        blob.size shouldBe data.size.toLong()
        blob.sha256 shouldBe sha(data)
        storage.open("originals/a/b/1").use { it.readAllBytes() }.contentEquals(data) shouldBe true
        storage.head("originals/a/b/1", 4).toList() shouldBe data.take(4)
        storage.head("originals/a/b/1", 1_000_000).size shouldBe data.size
    }

    @Test
    fun `a stream longer than the limit is refused and leaves nothing behind`() {
        shouldThrow<ObjectStorage.TooLarge> { storage.write("p/1", ByteArray(101).inputStream(), 100) }
        Files.exists(root.resolve("p/1")) shouldBe false
        Files.list(root.resolve(".tmp")).use { it.count() } shouldBe 0
    }

    @Test
    fun `writing an existing key replaces it`() {
        storage.write("k/1", "one".byteInputStream(), 10)
        storage.write("k/1", "two!".byteInputStream(), 10)
        String(storage.open("k/1").use { it.readAllBytes() }) shouldBe "two!"
    }

    @Test
    fun `concat joins parts in the given order`() {
        storage.write("u/1", "AAA".byteInputStream(), 10)
        storage.write("u/2", "BB".byteInputStream(), 10)
        storage.write("u/3", "C".byteInputStream(), 10)
        val blob = storage.concat(listOf("u/1", "u/2", "u/3"), "originals/x/1")
        String(storage.open("originals/x/1").use { it.readAllBytes() }) shouldBe "AAABBC"
        blob.size shouldBe 6
        blob.sha256 shouldBe sha("AAABBC".toByteArray())
    }

    @Test
    fun `delete and deletePrefix remove files and directories and ignore missing ones`() {
        storage.write("u/1/a", "x".byteInputStream(), 10)
        storage.write("u/1/b", "x".byteInputStream(), 10)
        storage.write("u/2/a", "x".byteInputStream(), 10)
        storage.delete("u/1/a")
        storage.delete("u/1/a")
        storage.deletePrefix("u/1")
        storage.deletePrefix("u/1")
        Files.exists(root.resolve("u/1")) shouldBe false
        Files.exists(root.resolve("u/2/a")) shouldBe true
    }

    @Test
    fun `keys that could leave the root are refused`() {
        val outside = dir.resolve("secret.txt").also { Files.writeString(it, "secret") }
        val bad =
            listOf(
                "../secret.txt",
                "a/../../secret.txt",
                "/etc/passwd",
                "a/./b",
                "a//b",
                "a/",
                "",
                ".",
                "..",
                ".hidden",
                "a/.hidden",
                "a\\b",
                """a\..\..\secret.txt""",
                "a\u0000b",
                "a b",
                "a%2e%2e/b",
                "%2e%2e/secret.txt",
                "C:/x",
                "a/b\n",
                "~/x",
                "a/" + "x".repeat(600),
            )
        for (key in bad) {
            withClue(
                "write $key",
            ) { shouldThrow<IllegalArgumentException> { storage.write(key, "x".byteInputStream(), 10) } }
            withClue("open $key") { shouldThrow<IllegalArgumentException> { storage.open(key) } }
            withClue("delete $key") { shouldThrow<IllegalArgumentException> { storage.delete(key) } }
            withClue("prefix $key") { shouldThrow<IllegalArgumentException> { storage.deletePrefix(key) } }
            withClue("head $key") { shouldThrow<IllegalArgumentException> { storage.head(key, 1) } }
        }
        Files.readString(outside) shouldBe "secret"
    }

    @Test
    fun `a symlink that points out of the root is not followed`() {
        val outside = Files.createDirectory(dir.resolve("outside"))
        storage // create root
        Files.createSymbolicLink(root.resolve("link"), outside)
        shouldThrow<IllegalArgumentException> { storage.write("link/evil", "x".byteInputStream(), 10) }
        Files.exists(outside.resolve("evil")) shouldBe false
        shouldThrow<IllegalArgumentException> { storage.deletePrefix("link") }
    }

    @Test
    fun `safe unusual names are fine`() {
        storage.write("originals/00000000-0000-4000-8000-000000000001/IMG_0401.v2-final.jpg", "x".byteInputStream(), 10)
        storage.open("originals/00000000-0000-4000-8000-000000000001/IMG_0401.v2-final.jpg").use { it.read() } shouldBe
            'x'.code
    }
}
