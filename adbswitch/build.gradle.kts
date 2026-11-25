plugins {
    id("com.android.application") version "9.4.1" apply false
    // MIUIX 0.9.4 使用 Kotlin 2.4.20 的 Compose compiler；AGP 9 内置 Kotlin 编译无需 kotlin-android
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}
