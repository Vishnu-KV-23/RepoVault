plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
}
android {
    namespace = "dev.repovault"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "dev.repovault"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging.resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "META-INF/versions/*/OSGI-INF/**")
}
dependencies {
    implementation(platform(libs.bom))
    implementation(libs.material)
    implementation(libs.icons)
    implementation(libs.activity)
    implementation(libs.navigation)
    implementation(libs.lifecycle)
    implementation(libs.preferences)
    implementation(libs.browser)
    implementation(libs.core)
    implementation(libs.coroutines)
    implementation(libs.jgit)
    implementation(libs.nop)
    implementation(libs.coil)
    implementation(libs.gif)
    implementation(libs.svg)
    implementation(libs.network)
    implementation(libs.markdown)
    implementation(libs.images)
    implementation(libs.code)
    implementation(libs.highlights)
    testImplementation(libs.junit)
}
