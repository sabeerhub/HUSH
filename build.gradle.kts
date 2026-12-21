// Top-level build file. Plugin versions are pinned to the toolchain the
// official Presage SmartSpectra Android docs require (checked 2026-12-21):
// AGP 8.10.1 or later, Kotlin 2.2.x, compileSdk 36.1 or later, minSdk 28+.
plugins {
    id("com.android.application") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.0" apply false
}
