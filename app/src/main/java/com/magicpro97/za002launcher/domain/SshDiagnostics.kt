package com.magicpro97.za002launcher.domain

import java.io.File
import java.io.FileInputStream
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

/** Read-only view of one shared-storage folder: only the files this app put there. */
internal interface SshShared {
    /** Paths relative to the folder, such as `logs/app.log`. Empty when the folder does not exist. */
    fun files(): List<String>
    fun open(path: String): FileInputStream
}

/** Virtual roots only. Never interpret a command using a shell. */
internal class SshDiagnostics(
    private val roots: Map<String, File>,
    private val shared: Map<String, SshShared>,
    private val state: () -> List<String>,
    private val snapshot: (List<String>) -> String,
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
            line(runCatching { snapshot(state()) }.getOrDefault("snapshot failed"))
            return out.flush()
        }
        if (cmd == "screenshot") {
            screenshot()
            return line("screenshot requested")
        }
        if (cmd == "ls") return (roots.keys + shared.keys).forEach { line(it) }
        val verb = cmd.substringBefore(' ')
        require(verb in listOf("ls", "cat", "tail"))
        val path = cmd.substringAfter(' ', "").trim().trimEnd('/')
        val name = path.substringBefore('/')
        val relative = path.substringAfter('/', "")
        require(relative.split('/').none { it == ".." || it == "." })
        val media = shared[name]
        if (media != null) {
            if (media is QuadStore) require(verb != "tail" && (verb != "ls" || relative.isEmpty()))
            val files = media.files()
            if (verb == "ls") {
                require(relative !in files)
                val folder = if (relative.isEmpty()) "" else "$relative/"
                files.filter { it.startsWith(folder) }.map { it.removePrefix(folder).substringBefore('/') }
                    .distinct().sorted().forEach { line(it) }
            } else {
                require(relative in files)
                media.open(relative).use { send(verb, it, out) }
            }
            return
        }
        val root = roots.getValue(name).canonicalFile
        val file = File(root, relative).canonicalFile
        require(file == root || file.path.startsWith(root.path + File.separator))
        if (verb == "ls") {
            if (file.exists()) requireNotNull(file.list()).sorted().forEach { line(it) }
        } else {
            require(file.isFile)
            file.inputStream().use { send(verb, it, out) }
        }
    }

    private fun send(verb: String, input: FileInputStream, out: OutputStream) {
        if (verb == "cat") {
            input.copyTo(out)
            return
        }
        // Bound memory even for a binary file or a very long line.
        val length = input.channel.size()
        val bytes = ByteArray(minOf(length, 65536L).toInt())
        input.channel.position(length - bytes.size)
        java.io.DataInputStream(input).readFully(bytes)
        val text = bytes.toString(Charsets.UTF_8).removeSuffix("\n")
        if (bytes.isNotEmpty()) text.lines().takeLast(10).forEach { out.write((it + "\n").toByteArray()) }
    }
}
