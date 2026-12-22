package com.magicpro97.za002launcher.domain

import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

internal const val HERMES = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIMaAksmv3GHJf7Eq6l+JWhkrXntvl27ASzjlTXmOvrBp"

internal fun sshFingerprint(key: String): String {
    val fields = key.trim().split(Regex("\\s+"))
    require(fields.first() == "ssh-ed25519" && fields.size >= 2)
    val blob = Base64.getDecoder().decode(fields[1])
    require(blob.size == 51 && blob.copyOf(19).contentEquals(
        "\u0000\u0000\u0000\u000bssh-ed25519\u0000\u0000\u0000 ".toByteArray()
    ))
    val digest = MessageDigest.getInstance("SHA-256").digest(blob)
    return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
}

internal fun sshEnabled(enabled: Boolean, approved: String?) = enabled && approved == HERMES

/** Virtual roots only. Never interpret a command using a shell. */
internal class SshDiagnostics(
    private val roots: Map<String, File>,
    private val state: () -> List<String>,
    private val snapshot: (List<String>) -> File,
    private val screenshot: () -> Unit,
) {
    fun execute(command: String, out: OutputStream) {
        fun line(value: String) = out.write((value + "\n").toByteArray())
        val cmd = command.trim()
        if (cmd == "state") {
            state().forEach(::line)
            return out.flush()
        }
        if (cmd == "snapshot") {
            line(runCatching { snapshot(state()).absolutePath }.getOrDefault("snapshot failed"))
            return out.flush()
        }
        if (cmd == "screenshot") {
            screenshot()
            return line("screenshot requested")
        }
        if (cmd == "ls") return roots.keys.forEach { line(it) }
        val verb = cmd.substringBefore(' ')
        require(verb in listOf("ls", "cat", "tail"))
        val path = cmd.substringAfter(' ', "").trim().trimEnd('/')
        val root = roots.getValue(path.substringBefore('/')).canonicalFile
        val relative = path.substringAfter('/', "")
        require(relative.split('/').none { it == ".." || it == "." })
        val file = File(root, relative).canonicalFile
        require(file == root || file.path.startsWith(root.path + File.separator))
        if (verb == "ls") {
            requireNotNull(file.list()).sorted().forEach { line(it) }
        } else {
            require(file.isFile)
            if (verb == "tail") {
                // Bound memory even for a binary file or a very long line.
                java.io.RandomAccessFile(file, "r").use { input ->
                    val bytes = ByteArray(minOf(input.length(), 65536L).toInt())
                    input.seek(input.length() - bytes.size)
                    input.readFully(bytes)
                    val text = bytes.toString(Charsets.UTF_8).removeSuffix("\n")
                    if (bytes.isNotEmpty()) text.lines().takeLast(10).forEach { line(it) }
                }
            } else file.inputStream().use { it.copyTo(out) }
        }
    }
}
