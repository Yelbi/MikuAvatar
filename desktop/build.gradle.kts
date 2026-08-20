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
    }
}
