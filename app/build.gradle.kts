import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.google.services)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
// XOR-masked and hex-encoded so `strings` on the APK does not show the key. Not security: SecretStoreImpl holds the same mask.
val geminiDefaultKeyRaw = (localProps.getProperty("geminiDefaultKey")?.takeIf { it.isNotBlank() }
    ?: System.getenv("GEMINI_DEFAULT_KEY")
    ?: "").trim()
val geminiKeyMask = "s7mm3ry-k3y-m4sk".toByteArray()
val geminiDefaultKey = geminiDefaultKeyRaw.toByteArray()
    .mapIndexed { i, b -> "%02x".format((b.toInt() xor geminiKeyMask[i % geminiKeyMask.size].toInt()) and 0xff) }
    .joinToString("")

android {
    namespace = "com.ishay.summery"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ishay.summery"
        minSdk = 29
        targetSdk = 35
        versionCode = 10
        versionName = "1.9.0"
        ndk { abiFilters += "arm64-v8a" }
        androidResources { localeFilters += listOf("en", "iw") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GEMINI_DEFAULT_KEY_MASKED", "\"$geminiDefaultKey\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs.useLegacyPackaging = false
    }

    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val sherpaVersion = "2.0.3"
val sherpaSha256 = "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50"
val sherpaAar = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaVersion.aar").asFile

val fetchSherpaOnnx by tasks.registering {
    description = "Downloads the sherpa-onnx release AAR (not committed) into app/libs."
    outputs.file(sherpaAar)
    onlyIf { !sherpaAar.exists() }
    doLast {
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { ins ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
        sherpaAar.parentFile.mkdirs()
        val tmp = File(sherpaAar.parentFile, sherpaAar.name + ".part")
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar"
        URI(url).toURL().openStream().use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
        val actual = sha256(tmp)
        if (actual != sherpaSha256) {
            tmp.delete()
            throw GradleException("sherpa-onnx AAR checksum mismatch: expected $sherpaSha256 got $actual")
        }
        check(tmp.renameTo(sherpaAar)) { "cannot move $tmp to $sherpaAar" }
    }
}

tasks.named("preBuild") { dependsOn(fetchSherpaOnnx) }

dependencies {
    implementation(project(":whisper"))
    implementation(files("libs/sherpa-onnx-$sherpaVersion.aar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.security.crypto)
    implementation(libs.play.services.auth)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.firestore)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
}
