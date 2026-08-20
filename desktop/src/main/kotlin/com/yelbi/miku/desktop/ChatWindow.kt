package com.yelbi.miku.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

private val MIKU_TEAL = Color(0xFF39C5BB)
private val PANEL = Color(0xFF14141C)

/**
 * Where the user talks to her: type a line, speak one, or hand her a file to look at.
 *
 * Her answers are not shown here on purpose — they go to the speech bubble above her head and
 * out through the speakers, which is the whole point of having her on the desktop rather than
 * in a chat box. This window is only the input side.
 */
@Composable
fun ApplicationScope.ChatWindow(
    onClose: () -> Unit,
    onSend: (String, List<File>) -> Unit,
    onListen: () -> Unit,
    listeningAvailable: Boolean,
    status: String,
    busy: Boolean,
) {
    var draft by remember { mutableStateOf("") }
    var attachments by remember { mutableStateOf(listOf<File>()) }

    fun send() {
        if (busy) return
        if (draft.isBlank() && attachments.isEmpty()) return
        onSend(draft, attachments)
        draft = ""
        attachments = emptyList()
    }

    Window(
        onCloseRequest = onClose,
        state = rememberWindowState(size = DpSize(460.dp, 260.dp)),
        title = "Hablar con Miku",
        resizable = true,
        alwaysOnTop = true,
    ) {
        Column(
            Modifier.fillMaxSize().background(PANEL).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Dile algo", color = MIKU_TEAL) },
                singleLine = false,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
            )

            if (attachments.isNotEmpty()) {
                Text(
                    text = "Le enseñas: " + attachments.joinToString { it.name },
                    color = Color(0xFFBFBFC7),
                    fontSize = 12.sp,
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { chooseFiles()?.let { attachments = attachments + it } },
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF2A2A38)),
                ) { Text("Adjuntar", color = Color.White) }

                Button(
                    onClick = onListen,
                    enabled = listeningAvailable && !busy,
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF2A2A38)),
                ) { Text(if (listeningAvailable) "Hablar" else "Sin micro", color = Color.White) }

                Button(
                    onClick = { send() },
                    enabled = !busy,
                    modifier = Modifier.width(120.dp),
                    colors = ButtonDefaults.buttonColors(backgroundColor = MIKU_TEAL),
                ) { Text("Enviar", color = Color.Black) }
            }

            Text(status, color = Color(0xFF8F8FA0), fontSize = 12.sp)
        }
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
