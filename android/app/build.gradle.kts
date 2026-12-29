plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Native code: when the TinyASR static libraries are present (built by build.sh), the JNI library is compiled with
// CMake. Without them, prebuilt libava_jni.so files in src/main/jniLibs are packaged as they are.
val allAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val useCmake = allAbis.any { file("src/main/cpp/libs/$it/libtinyasr.a").exists() }
val abis = if (useCmake) allAbis.filter { file("src/main/cpp/libs/$it/libtinyasr.a").exists() }
           else allAbis.filter { file("src/main/jniLibs/$it/libava_jni.so").exists() }

android {
    namespace = "com.heab1920.ava"
    compileSdk = 34
    ndkVersion = "26.3.11579264"
    defaultConfig {
        applicationId = "com.heab1920.ava"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "1.3.3"
        ndk { abiFilters += abis }
        if (useCmake) externalNativeBuild { cmake { cppFlags += "" } }
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    if (useCmake) externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    testImplementation("junit:junit:4.13.2")
}
