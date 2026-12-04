import java.util.Properties
import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val keystoreProperties = Properties().apply {
    rootProject.file("keystore/keystore.properties").inputStream().use { load(it) }
}

// Vendor GGML libraries stay inside an asset, outside the app linker namespace.
// The packaged native executable loads them in its own address space.
val genieXRuntime by configurations.creating
dependencies { implementation("com.google.mlkit:language-id:17.0.6") }

dependencies { genieXRuntime("com.qualcomm.qti:geniex-android:0.10.0@aar") }
val genieXAssets = layout.buildDirectory.dir("generated/geniex/assets")
val prepareGenieX by tasks.registering {
    inputs.files(genieXRuntime)
    outputs.dir(genieXAssets)
    doLast {
        val aar = genieXRuntime.singleFile
        val hash = MessageDigest.getInstance("SHA-256").digest(aar.readBytes()).joinToString("") { "%02x".format(it) }
        check(hash == "3a40def4890fe4991d3547acf8bcfa9f1be491ad7790a1cb5d26bbecb2dde69b") { "GenieX AAR checksum mismatch" }
        val folder = genieXAssets.get().dir("npu").asFile.apply { mkdirs() }
        ZipFile(aar).use { source ->
            ZipOutputStream(folder.resolve("runtime.zip").outputStream()).use { target ->
                source.entries().asSequence().filter {
                    val name = it.name.substringAfterLast('/')
                    it.name.startsWith("jni/arm64-v8a/") && name.endsWith(".so") &&
                        (name == "libgeniex.so" || listOf("geniex_plugin_llama", "ggml", "llama", "mtmd", "libomp").any(name::contains))
                }.sortedBy { it.name }.forEach {
                    target.putNextEntry(ZipEntry(it.name.substringAfterLast('/')).apply { time = 0L })
                    source.getInputStream(it).use { input -> input.copyTo(target) }
                    target.closeEntry()
                }
            }
        }
    }
}
tasks.named("preBuild").configure { dependsOn(prepareGenieX) }

android {
    namespace = "com.tools123.epubreader"
    compileSdk = 36

    defaultConfig {
        val managedAi = if (providers.gradleProperty("managedAiDeployment").orNull == "true") {
            val config = JsonSlurper().parse(rootProject.file("model-service-local/client/model-access.json")) as Map<*, *>
            (config["baseUrl"] as String).trimEnd('/') + "/ai/v1"
        } else providers.gradleProperty("managedAiEndpoint").orElse("").get()
        require(managedAi.isEmpty() || managedAi == "http://127.0.0.1:18491/v1" ||
            managedAi.matches(Regex("https://[a-zA-Z0-9.:-]+/[a-zA-Z0-9/_-]+")))
        buildConfigField("String", "MANAGED_AI", "\"" + managedAi + "\"")
        applicationId = "com.tools123.epubreader"
        minSdk = 31
        targetSdk = 36
        versionCode = 621
        versionName = "1.0.621"
        ndk {
            val targetAbi = providers.gradleProperty("targetAbi").orElse("arm64-v8a").get()
            require(targetAbi == "arm64-v8a") { "Only arm64-v8a is supported; requested: $targetAbi" }
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keystore/${keystoreProperties.getProperty("storeFile")}")
            storePassword = keystoreProperties.getProperty("storePassword")
            keyAlias = keystoreProperties.getProperty("keyAlias")
            keyPassword = keystoreProperties.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        jniLibs {
            pickFirsts += "**/libc++_shared.so"
            // Compress native libraries in APKs; Android extracts them on installation.
            useLegacyPackaging = true
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    androidResources { ignoreAssetsPatterns += "*.onnx" }
    sourceSets {
        getByName("debug").assets.srcDir(rootProject.file("browser-translate/bundle"))
        getByName("main").assets.srcDir(rootProject.file("model-service-local/client"))
        getByName("main").assets.srcDir(genieXAssets)
        getByName("test") {
            resources.srcDirs("src/main/assets")
            resources.srcDir(rootProject.file("browser-translate/bundle"))
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.jsoup)
    implementation("org.commonmark:commonmark:0.32.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.32.0")
    implementation(libs.coil.compose)
    implementation("com.android.billingclient:billing:8.3.0")
    implementation(libs.pdfbox.android)
    implementation(libs.zxing.core)
    implementation(libs.llama.android)
    implementation(libs.onnxruntime.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
