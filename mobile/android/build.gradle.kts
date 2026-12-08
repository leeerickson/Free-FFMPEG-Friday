plugins {
    id("com.android.application") version "9.2.1" apply false
    // AGP 9 compiles Kotlin itself; this only pins the Kotlin version it uses
    // (StreamPack 3.2 is built with Kotlin 2.4).
    id("org.jetbrains.kotlin.android") version "2.4.10" apply false
}
