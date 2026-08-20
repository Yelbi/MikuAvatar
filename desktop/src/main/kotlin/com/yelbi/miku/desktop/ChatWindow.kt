package com.yelbi.miku.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

private val TEAL = Color(0xFF39C5BB)
private val TEAL_DIM = Color(0xFF2A8F89)
private val PINK = Color(0xFFE85C9A)
private val BACKDROP = Color(0xFF0E0E14)
private val SURFACE = Color(0xFF181822)
private val SURFACE_HIGH = Color(0xFF22222E)
private val TEXT = Color(0xFFE8E8F0)
private val TEXT_DIM = Color(0xFF8B8B9C)

/**
 * Where the user talks to her: type a line, speak one, or hand her a file to look at.
 *
 * Her answers land in the speech bubble above her head and come out of the speakers rather than
 * scrolling past in here — she is a character on the desktop, not a chat log. This window shows
 * only the last thing she said, as a reminder of where the conversation is.
 */
@Composable
fun ApplicationScope.ChatWindow(
    portrait: ImageBitmap,
    onClose: () -> Unit,
    onSend: (String, List<File>) -> Unit,
    onListen: () -> Unit,
    onTestMicrophone: () -> Unit,
    listeningAvailable: Boolean,
    lastSaid: String?,
    status: String,
    voiceDescription: String,
    busy: Boolean,
) {
    var draft by remember { mutableStateOf("") }
    var attachments by remember { mutableStateOf(listOf<File>()) }

    fun send() {
        if (busy || (draft.isBlank() && attachments.isEmpty())) return
        onSend(draft, attachments)
        draft = ""
        attachments = emptyList()
    }

    Window(
        onCloseRequest = onClose,
        state = rememberWindowState(size = DpSize(520.dp, 420.dp)),
        title = "Hablar con Miku",
        resizable = true,
        alwaysOnTop = true,
    ) {
        Column(Modifier.fillMaxSize().background(BACKDROP)) {

            Header(portrait, busy, voiceDescription)

            Column(
                Modifier.fillMaxSize().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                LastLine(lastSaid)

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Escríbele algo…", color = TEXT_DIM) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = TEXT, fontSize = 14.sp),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    colors = TextFieldDefaults.outlinedTextFieldColors(
                        textColor = TEXT,
                        cursorColor = TEAL,
                        focusedBorderColor = TEAL,
                        unfocusedBorderColor = SURFACE_HIGH,
                        backgroundColor = SURFACE,
                    ),
                )

                if (attachments.isNotEmpty()) {
                    AttachmentRow(attachments) { attachments = attachments - it }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton(
                        label = "Adjuntar",
                        accent = SURFACE_HIGH,
                        textColor = TEXT,
                        enabled = true,
                    ) { chooseFiles()?.let { attachments = attachments + it } }

                    PillButton(
                        label = if (listeningAvailable) "Hablar" else "Sin micro",
                        accent = if (listeningAvailable) PINK else SURFACE_HIGH,
                        textColor = if (listeningAvailable) Color.White else TEXT_DIM,
                        enabled = listeningAvailable && !busy,
                        onClick = onListen,
                    )

                    Spacer(Modifier.width(1.dp).height(1.dp))

                    PillButton(
                        label = "Enviar",
                        accent = if (busy) TEAL_DIM else TEAL,
                        textColor = Color(0xFF08131A),
                        enabled = !busy,
                        onClick = { send() },
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(status, color = TEXT_DIM, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.clickable(enabled = !busy, onClick = onTestMicrophone)
                            .padding(start = 8.dp),
                    ) {
                        Text("probar micro", color = TEAL_DIM, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(portrait: ImageBitmap, busy: Boolean, voiceDescription: String) {
    Row(
        Modifier.fillMaxWidth().background(SURFACE).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(46.dp)
                .background(Color(0xFF10303A), CircleShape)
                .border(2.dp, TEAL, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = portrait,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.None,
                modifier = Modifier.size(36.dp),
            )
        }

        Column(Modifier.weight(1f)) {
            Text("Hatsune Miku", color = TEXT, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = if (busy) "pensando…" else "voz: $voiceDescription",
                color = if (busy) TEAL else TEXT_DIM,
                fontSize = 11.sp,
            )
        }

        if (busy) {
            CircularProgressIndicator(color = TEAL, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        } else {
            Box(Modifier.size(9.dp).background(TEAL, CircleShape))
        }
    }
}

/** The last thing she said, so the window is not a blank box between turns. */
@Composable
private fun LastLine(text: String?) {
    Box(
        Modifier.fillMaxWidth()
            .background(SURFACE, RoundedCornerShape(12.dp))
            .border(1.dp, SURFACE_HIGH, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
        Text(
            text = text ?: "Todavía no ha dicho nada.",
            color = if (text == null) TEXT_DIM else TEXT,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun AttachmentRow(files: List<File>, onRemove: (File) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Le enseñas", color = TEAL, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        files.forEach { file ->
            Row(
                Modifier.fillMaxWidth()
                    .background(SURFACE, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(file.name, color = TEXT, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Box(
                    Modifier.background(SURFACE_HIGH, RoundedCornerShape(6.dp))
                        .clickable { onRemove(file) }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("quitar", color = TEXT_DIM, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun PillButton(
    label: String,
    accent: Color,
    textColor: Color,
    enabled: Boolean,
    onClick: () -> Unit = {},
) {
    Box(
        Modifier
            .background(if (enabled) accent else SURFACE, RoundedCornerShape(10.dp))
            .let { if (enabled) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 18.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) textColor else TEXT_DIM,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** A plain Swing file picker; Compose Desktop has no dialog of its own. */
private fun chooseFiles(): List<File>? {
    val chooser = JFileChooser().apply {
        isMultiSelectionEnabled = true
        dialogTitle = "Enséñale una imagen o un documento"
        fileFilter = FileNameExtensionFilter(
            "Imágenes y documentos",
            "png", "jpg", "jpeg", "webp", "gif", "bmp",
            "pdf", "txt", "md", "csv", "json", "kt", "java", "py", "log",
        )
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
        chooser.selectedFiles.toList()
    } else {
        null
    }
}
