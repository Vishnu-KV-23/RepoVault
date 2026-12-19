buildscript {
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
plugins {
    alias(libs.plugins.android) apply false
    alias(libs.plugins.compose) apply false
}
