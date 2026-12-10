plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 は Kotlin を内蔵。Compose コンパイラだけ KGP と同じ版で宣言する
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
