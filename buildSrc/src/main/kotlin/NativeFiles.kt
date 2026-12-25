import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import java.util.zip.GZIPInputStream

fun File.properties() = Properties().also { p -> inputStream().use { p.load(it) } }

fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { stream ->
        val buffer = ByteArray(65536)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return HexFormat.of().formatHex(digest.digest())
}

fun File.verifySha256(expected: String) {
    check(sha256() == expected) { "Checksum mismatch for $name; expected $expected" }
}

// Gradle Sync excludes .gitignore, which is an input to Zig's uucode dependency.
fun File.unpackTarGz(destination: File) {
    TarArchiveInputStream(GZIPInputStream(inputStream().buffered())).use { tar ->
        while (true) {
            val entry = tar.nextEntry ?: break
            val file = destination.resolve(entry.name).normalize()
            require(file.startsWith(destination) && !entry.isLink && !entry.isSymbolicLink)
            if (entry.isDirectory) continue
            require(entry.isFile)
            file.parentFile.mkdirs()
            file.outputStream().use { tar.copyTo(it) }
            if (entry.mode and 0b001001001 != 0) file.setExecutable(true)
        }
    }
}
