plugins {
    alias(libs.plugins.android.application) apply false
    // Not applied in :app (AGP 9 has built-in Kotlin); listed only to raise its bundled Kotlin 2.2.10.
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}
