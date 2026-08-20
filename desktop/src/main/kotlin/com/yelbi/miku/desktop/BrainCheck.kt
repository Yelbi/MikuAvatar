package com.yelbi.miku.desktop

import com.yelbi.miku.brain.BrainConfigLoader
import com.yelbi.miku.brain.Document
import com.yelbi.miku.brain.MikuBrain
import com.yelbi.miku.brain.Reply
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * A quick end-to-end check of her brain, without launching the avatar.
 *
 * Run with `./gradlew :desktop:brainCheck`. Optional arguments: a message, then any number of
 * image or document paths to show her.
 */
fun main(args: Array<String>) = runBlocking {
    val config = BrainConfigLoader.load()
    if (config == null) {
        println("Sin API key. Pon ollama.apiKey en ${BrainConfigLoader.defaultFile()}")
        return@runBlocking
    }
    println("modelo: ${config.model}")

    val brain = MikuBrain(config)
    val message = args.firstOrNull() ?: "Hola Miku, ¿quién eres y qué te gusta hacer?"

    val attachments = args.drop(1).map(::File).filter { it.isFile }
    val (images, documents) = DocumentReader.split(attachments)

    images.forEach { println("imagen: ${it.name}") }
    documents.forEach { println("documento: ${it.name}") }

    when (val reply = brain.ask(
        text = message,
        images = images.map { it.readBytes() },
        documents = documents.map { Document(it.name, DocumentReader.read(it)) },
    )) {
        is Reply.Said -> println("\nMiku: ${reply.text}")
        is Reply.Failed -> println("\nFalló: ${reply.reason}")
    }
}
