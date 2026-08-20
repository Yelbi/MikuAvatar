package com.yelbi.miku.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Turns a file into the plain text she reads.
 *
 * PDFs go through poppler's `pdftotext` when it is installed; everything else is read as text,
 * which covers notes, code and markdown. Binary formats she cannot read say so plainly rather
 * than handing her a screenful of mojibake.
 */
object DocumentReader {

    /** Extensions treated as pictures to look at rather than documents to read. */
    val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    /** Splits a pile of files into the ones she looks at and the ones she reads. */
    fun split(files: List<File>): Pair<List<File>, List<File>> =
        files.partition { it.extension.lowercase() in IMAGE_EXTENSIONS }

    fun read(file: File): String = when (file.extension.lowercase()) {
        "pdf" -> readPdf(file)
        in TEXT_EXTENSIONS -> file.readText()
        else -> if (looksLikeText(file)) file.readText() else "[No puedo leer ${file.name}]"
    }

    private fun readPdf(file: File): String {
        val binary = which("pdftotext") ?: return "[Hace falta pdftotext para leer ${file.name}]"
        return try {
            val process = ProcessBuilder(binary, "-layout", file.absolutePath, "-")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val text = process.inputStream.bufferedReader().readText()
            process.waitFor(30, TimeUnit.SECONDS)
            text.ifBlank { "[${file.name} no tiene texto extraíble, quizá sea un escaneo]" }
        } catch (e: Exception) {
            "[No pude leer ${file.name}: ${e.message}]"
        }
    }

    /** A file is text enough if its first kilobyte has no NUL bytes. */
    private fun looksLikeText(file: File): Boolean =
        runCatching {
            file.inputStream().use { stream ->
                val head = ByteArray(1024)
                val read = stream.read(head)
                (0 until maxOf(read, 0)).none { head[it] == 0.toByte() }
            }
        }.getOrDefault(false)

    private fun which(binary: String): String? =
        System.getenv("PATH")?.split(':')
            ?.map { File(it, binary) }
            ?.firstOrNull { it.canExecute() }
            ?.absolutePath

    private val TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "csv", "json", "xml", "yaml", "yml",
        "kt", "java", "py", "js", "ts", "sh", "html", "css", "log", "conf", "ini", "toml",
    )
}
