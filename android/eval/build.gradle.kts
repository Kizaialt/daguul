// Command-line tool: plays recordings through the app's own code on a PC, to measure how well the text follows.
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("app.prompter.eval.MainKt")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.serialization.json)
}
