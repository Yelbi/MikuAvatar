package com.yelbi.miku.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocumentReaderTest {

    @Test
    fun `pictures are separated from things to read`() {
        val files = listOf(
            File("foto.PNG"), File("captura.jpg"), File("notas.md"),
            File("informe.pdf"), File("datos.csv"),
        )
        val (images, documents) = DocumentReader.split(files)

        assertEquals(listOf("foto.PNG", "captura.jpg"), images.map { it.name })
        assertEquals(listOf("notas.md", "informe.pdf", "datos.csv"), documents.map { it.name })
    }

    @Test
    fun `plain text comes back as itself`() {
        val file = File.createTempFile("miku-doc", ".md")
        file.writeText("# Título\nUna línea con acentos: café, año.")
        assertTrue(DocumentReader.read(file).contains("café, año"))
        file.delete()
    }

    @Test
    fun `something unreadable says so instead of returning rubbish`() {
        val file = File.createTempFile("miku-doc", ".bin")
        file.writeBytes(byteArrayOf(0, 1, 2, 0, 3, 4))
        assertTrue(DocumentReader.read(file).startsWith("[No puedo leer"))
        file.delete()
    }
}
