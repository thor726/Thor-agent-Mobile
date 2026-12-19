// Root build file — Thor Agent Mobile (Kotlin native, Compose Material 3)
plugins {
    id("com.android.application") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.1.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.21" apply false
    id("com.google.devtools.ksp") version "2.1.21-2.0.1" apply false
    // Push FCM tahap 2: plugin hanya diterapkan di :app bila
    // app/google-services.json ada (lihat app/build.gradle.kts).
    id("com.google.gms.google-services") version "4.4.2" apply false
}
