plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
}

/** A quick end-to-end check of her brain, without launching the avatar. */
tasks.register<JavaExec>("brainCheck") {
    group = "verification"
    description = "Sends one message to Ollama as Miku and prints the reply"
    mainClass.set("com.yelbi.miku.desktop.BrainCheckKt")
    classpath = sourceSets["main"].runtimeClasspath
    if (project.hasProperty("args")) {
        args((project.property("args") as String).split("|"))
    }
}

compose.desktop {
    application {
        mainClass = "com.yelbi.miku.desktop.MainKt"

        nativeDistributions {
            // The packaged build ships a trimmed JRE built by jlink, which leaves out anything
            // Compose does not itself reference. Her brain talks HTTPS, so the HTTP client and
            // the elliptic-curve provider have to be asked for explicitly — without them the
            // app dies on startup with ClassNotFoundException, but only when packaged.
            modules("java.net.http", "jdk.crypto.ec", "java.naming")

            packageName = "Miku"
            packageVersion = "1.0.0"
            description = "Un avatar de Hatsune Miku que vive en el escritorio"
        }
    }
}
