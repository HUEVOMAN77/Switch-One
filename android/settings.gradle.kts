pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("com.android.application") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
    // KSP >= 2.3.10: corrige la resolución de la clase R con el Kotlin
    // integrado de AGP 9; 2.3.13 es la última estable conocida (2026-11-08).
    // Desde KSP 2.3.0 la versión ya no lleva prefijo de versión de Kotlin.
    id("com.google.devtools.ksp") version "2.3.13" apply false
    id("com.google.dagger.hilt.android") version "2.60.1" apply false
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "kyvren"
// KYVREN: la única app de esta rama. El código compartido que compila vive en
// android/app/src (motor, porter, entorno, lanzamiento e interfaz feature/kyvren);
// el módulo de Switch One no existe en esta rama.
include(":kyvren")
