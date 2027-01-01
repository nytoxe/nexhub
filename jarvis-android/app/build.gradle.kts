import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// ---------------------------------------------------------------------------
// Moteurs vocaux (mot d'activation, reconnaissance et voix, tout en local).
// Trop lourds pour Git : ils sont telecharges une seule fois, a la premiere
// ouverture du projet, depuis les versions officielles de sherpa-onnx, puis
// verifies par empreinte SHA-256.
// ---------------------------------------------------------------------------
val sherpaVersion = "2.0.4"
val sherpaReleases = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
val voiceCache = rootProject.layout.projectDirectory.dir(".gradle/voice-cache").asFile

fun fetch(path: String, sha256: String): File {
    val target = File(voiceCache, path.substringAfterLast('/'))
    fun digest(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    if (target.exists() && digest(target) == sha256) return target
    voiceCache.mkdirs()
    logger.lifecycle("Telechargement de ${target.name}...")
    URI("$sherpaReleases/$path").toURL().openStream().use { input -> target.outputStream().use { input.copyTo(it) } }
    check(digest(target) == sha256) { "Empreinte SHA-256 incorrecte pour ${target.name}" }
    return target
}

fun installModel(folder: String, archive: String, sha256: String, files: Map<String, String>) {
    val dest = file("src/main/assets/$folder")
    if (files.values.all { File(dest, it).exists() }) return
    val tar = fetch(archive, sha256)
    copy {
        from(tarTree(resources.bzip2(tar)))
        into(dest)
        includeEmptyDirs = false
        eachFile {
            val renamed = files[name]
            if (renamed == null || relativePath.segments.size != 2) exclude() else path = renamed
        }
    }
}

if (!file("libs/sherpa-onnx-$sherpaVersion.aar").exists()) {
    val aar = fetch("v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar", "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc")
    copy { from(aar); into("libs") }
}
installModel(
    "kws", "kws-models/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20.tar.bz2",
    "68447f4fbc67e70eee3a93961f36e81e98f47aef73ce7e7ca00885c6cd3616a6",
    mapOf(
        "encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx" to "encoder.onnx",
        "decoder-epoch-13-avg-2-chunk-16-left-64.onnx" to "decoder.onnx",
        "joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx" to "joiner.onnx",
        "tokens.txt" to "tokens.txt",
    ),
)
installModel(
    "asr", "asr-models/sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06.tar.bz2",
    "e6ffd3dc43725cd6c8137b05c739f15607d0df946b9b90eb141e10059efca024",
    listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt").associateWith { it },
)
installModel(
    "tts", "tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
    "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427",
    listOf(
        "duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx",
        "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin",
    ).associateWith { it },
)

val keystoreProperties = Properties().apply {
    val f = rootProject.file("signature/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.jarvis"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.jarvis.assistant"
        minSdk = 31
        targetSdk = 35
        versionCode = 4
        versionName = "1.0.3"
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file("signature/" + keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    // Play Protect peut bloquer l'installation par fichier d'une application qui
    // demande l'acces aux notifications : la version "essentiel" s'en passe.
    flavorDimensions += "acces"
    productFlavors {
        create("essentiel") { dimension = "acces"; buildConfigField("boolean", "NOTIFICATION_ACCESS", "false") }
        create("complet") { dimension = "acces"; buildConfigField("boolean", "NOTIFICATION_ACCESS", "true") }
    }

    buildTypes {
        release {
            // Pas de reduction de code : les bibliotheques vocales sont appelees
            // depuis du code natif, qui retrouve les classes par leur nom.
            isMinifyEnabled = false
            // Sans cle personnelle, l'APK est signe avec la cle de developpement.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/INDEX.LIST", "/META-INF/DEPENDENCIES")
        jniLibs.excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
    }
    lint {
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(files("libs/sherpa-onnx-$sherpaVersion.aar"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.work)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization)
    implementation(libs.ktor.core)
    implementation(libs.ktor.okhttp)
    implementation(libs.ktor.websockets)
}
