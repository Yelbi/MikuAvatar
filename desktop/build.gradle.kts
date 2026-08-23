plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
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
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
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
            // Compose does not itself reference. Her brain talks HTTPS, so the elliptic-curve
            // provider has to be asked for explicitly or the handshake fails — and only in the
            // packaged build, never under ./gradlew run.
            // jdk.localedata or the packaged runtime only knows English, and she writes
            // "Mon 24 de Aug" where she means "lunes 24 de agosto". jlink drops it by default
            // and nothing complains — the dates just come out in the wrong language.
            modules("jdk.crypto.ec", "java.naming", "jdk.localedata")

            packageName = "Miku"
            packageVersion = "1.0.0"
            description = "Un avatar de Hatsune Miku que vive en el escritorio"
        }
    }
}
