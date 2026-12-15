// Pure Kotlin (no Android): parser, normalizer, matcher, extractor, aligner. Shared by :app and :eval.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
}
