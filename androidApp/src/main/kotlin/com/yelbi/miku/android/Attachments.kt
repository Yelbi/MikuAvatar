package com.yelbi.miku.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import com.yelbi.miku.brain.Document
import java.io.ByteArrayOutputStream

/** A file the user picked, already turned into something she can be shown. */
class Attachment(
    val name: String,
    /** Pictures to look at: the original image, or pages rendered from a PDF. */
    val images: List<ByteArray> = emptyList(),
    /** Text to read. */
    val document: Document? = null,
)

/**
 * Turns a picked file into pictures or text.
 *
 * PDFs are rendered to images rather than parsed: Android has no text extractor in the
 * platform, but it does have [PdfRenderer], and the model can read a page perfectly well by
 * looking at it. That also handles scanned documents, which a text extractor could not.
 */
object Attachments {

    /** Enough of a document to answer questions about it without sending a whole book. */
    private const val MAX_PDF_PAGES = 4
    private const val PDF_RENDER_WIDTH = 1240
    private const val MAX_TEXT_CHARACTERS = 12_000

    fun read(context: Context, uri: Uri): Attachment {
        val name = displayName(context, uri)
        val type = context.contentResolver.getType(uri).orEmpty()

        return when {
            type.startsWith("image/") -> Attachment(name, images = listOfNotNull(bytes(context, uri)))
            type == "application/pdf" -> Attachment(name, images = renderPdf(context, uri))
            else -> Attachment(name, document = Document(name, text(context, uri)))
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) return cursor.getString(column)
        }
        return uri.lastPathSegment ?: "archivo"
    }

    private fun bytes(context: Context, uri: Uri): ByteArray? =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()

    private fun text(context: Context, uri: Uri): String =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                it.bufferedReader().readText().take(MAX_TEXT_CHARACTERS)
            }.orEmpty()
        }.getOrElse { "[No pude leer el archivo: ${it.message}]" }

    private fun renderPdf(context: Context, uri: Uri): List<ByteArray> = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r").use { descriptor ->
            if (descriptor == null) return emptyList()

            PdfRenderer(descriptor).use { pdf ->
                (0 until minOf(pdf.pageCount, MAX_PDF_PAGES)).mapNotNull { index ->
                    pdf.openPage(index).use { page ->
                        val scale = PDF_RENDER_WIDTH.toFloat() / page.width
                        val bitmap = Bitmap.createBitmap(
                            PDF_RENDER_WIDTH,
                            (page.height * scale).toInt(),
                            Bitmap.Config.ARGB_8888,
                        )
                        // Pages are transparent where they are blank, which reads as black
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        ByteArrayOutputStream().use { out ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                            bitmap.recycle()
                            out.toByteArray()
                        }
                    }
                }
            }
        }
    }.getOrDefault(emptyList())
}
