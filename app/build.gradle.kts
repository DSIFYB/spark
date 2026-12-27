plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "dev.lumen.chat"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.lumen.chat.preview"
        minSdk = 26
        targetSdk = 34
        versionCode = 103
        versionName = "6.0.4"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    kotlinOptions { jvmTarget = "11" }
    packaging { resources { excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/versions/**") } }
}
dependencies {
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation(files("../vendor/okhttp-4.12.0.jar"))
    implementation(files("../vendor/okio-jvm-3.6.0.jar"))
    implementation(files("../vendor/jsoup-1.24.1.jar"))
}
