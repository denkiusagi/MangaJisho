plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.du.mangajisho"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.du.mangajisho"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // libonnxruntime.so is large per ABI; arm64 covers all modern phones and
        // x86_64 covers the emulator. Revisit if 32-bit support is ever needed.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    // Quantized ONNX weights are high-entropy; skip compression CPU/time.
    aaptOptions {
        noCompress += "onnx"
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    // handlebars.java minus nashorn-core: the Nashorn JS-helper engine can't
    // dex on minSdk 26 (const-method-handle needs API 28+), and this app never
    // uses JS helpers (all 29 helpers are JVM implementations).
    implementation(libs.handlebars) {
        exclude(group = "org.openjdk.nashorn", module = "nashorn-core")
    }
    implementation(libs.litert)
    implementation(libs.onnxruntime)
    implementation(project(":hoshidicts"))
    testImplementation(libs.junit)
    // Real org.json for JVM unit tests (shadows android.jar's stub so the
    // dictionary HTML renderers can be tested against real dictionary data).
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// Workaround for LiteRT 2.2.0 AAR packaging bug: both `litert` and `litert-api`
// AARs declare `package="com.google.ai.edge.litert"`, which trips the manifest
// merger's duplicate-namespace check. Rename the namespace in the `litert-api`
// manifest to `com.google.ai.edge.litert.api` before the manifest is merged
// (same fix yomihon applies). Remove once a fixed LiteRT ships.
tasks.matching { it.name.startsWith("process") && it.name.contains("Manifest") }.configureEach {
    doFirst {
        inputs.files.files.forEach { file ->
            if (file.isDirectory) {
                file.walkTopDown().filter {
                    it.name == "AndroidManifest.xml" && it.path.contains("litert-api")
                }.forEach { xmlFile ->
                    val text = xmlFile.readText()
                    if (text.contains("package=\"com.google.ai.edge.litert\"")) {
                        xmlFile.writeText(
                            text.replace(
                                "package=\"com.google.ai.edge.litert\"",
                                "package=\"com.google.ai.edge.litert.api\""
                            )
                        )
                    }
                }
            } else if (file.name == "AndroidManifest.xml" && file.path.contains("litert-api")) {
                val text = file.readText()
                if (text.contains("package=\"com.google.ai.edge.litert\"")) {
                    file.writeText(
                        text.replace(
                            "package=\"com.google.ai.edge.litert\"",
                            "package=\"com.google.ai.edge.litert.api\""
                        )
                    )
                }
            }
        }
    }
}