import com.android.build.api.variant.FilterConfiguration
import com.android.build.api.variant.VariantOutputConfiguration
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// OCR model weights (~251 MB) normally live outside the APK and are downloaded
// on demand (see ModelRepository). A bundled dev build packages them from
// src/models/assets; :app:downloadOcrModels fills missing files there from the
// pinned Gradle manifest before the debug assets are merged:
//
//   .\gradlew.bat assembleDebug                          (models bundled - default)
//   .\gradlew.bat assembleDebug -PmjBundleModels=false   (download-only, small APK)
//
// The release build type always unbundles them, so a shipping APK can never
// accidentally carry 251 MB of weights.
val bundleModels = providers.gradleProperty("mjBundleModels").orNull?.toBoolean() ?: true

// GitHub repository the in-app updater reads releases from. Override with
// -PmjUpdateRepo=<owner>/<repo> (used for testing against a scratch feed).
val updateRepo = providers.gradleProperty("mjUpdateRepo").orNull?.also {
    require(Regex("""[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+""").matches(it)) {
        "mjUpdateRepo must look like <owner>/<repo>, got: $it"
    }
} ?: "denkiusagi/MangaJisho"

// Large model weights are deliberately not stored in Git. This task fills the asset
// directory from the pinned catalogue in `gradle/ocr-models.json`; existing
// files of the expected size are left alone, so a local copy survives and only
// missing/size-mismatched entries are downloaded. -PmjVerifyModels=true also
// hashes existing files. Override the directory with -PmjModelsDir=<path>
// (relative paths are resolved from the repository root).
val ocrModelsDir = providers.gradleProperty("mjModelsDir").orNull
    ?.let { rootProject.file(it) }
    ?: layout.projectDirectory.dir("src/models/assets").asFile

val downloadOcrModels = tasks.register<app.mangajisho.gradle.DownloadOcrModelsTask>("downloadOcrModels") {
    manifest = rootProject.layout.projectDirectory.file("gradle/ocr-models.json").asFile
    outputDir = ocrModelsDir
    setVerifyExisting(providers.gradleProperty("mjVerifyModels").orNull?.toBoolean() ?: false)
}

if (bundleModels) {
    tasks.matching { it.name == "mergeDebugAssets" }.configureEach {
        dependsOn(downloadOcrModels)
    }
}

// App versions come from reachable vMAJOR.MINOR.PATCH tags. The release branch
// (master) shows only that tag; other branches include their sanitized branch
// name and the current commit hash, e.g. v0.4.2-feature-reader-fix-8a96265.
// providers.exec makes git state a configuration-cache input, so branch/hash
// changes invalidate a cached configuration instead of leaving a stale APK
// version behind.
val gitOutput: (List<String>) -> String? = { args ->
    val output = providers.exec {
        commandLine("git", *args.toTypedArray())
        isIgnoreExitValue = true
    }
    val exitCode = runCatching { output.result.get().exitValue }.getOrNull()
    if (exitCode == 0) {
        runCatching { output.standardOutput.asText.get().trim() }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
    } else {
        null
    }
}

val githubRef = providers.environmentVariable("GITHUB_REF").orNull
val githubRefName = providers.environmentVariable("GITHUB_REF_NAME").orNull
val githubHeadRef = providers.environmentVariable("GITHUB_HEAD_REF").orNull
val isGitHubTagBuild = githubRef?.startsWith("refs/tags/") == true
val branchName = when {
    isGitHubTagBuild -> "master"
    !githubHeadRef.isNullOrBlank() -> githubHeadRef
    githubRef?.startsWith("refs/heads/") == true -> githubRef.removePrefix("refs/heads/")
    !githubRefName.isNullOrBlank() -> githubRefName
    else -> gitOutput(listOf("branch", "--show-current")).orEmpty().ifBlank { "detached" }
}

val describedVersion = gitOutput(
    listOf("describe", "--tags", "--long", "--dirty", "--always", "--match", "v[0-9]*")
).orEmpty()
val describedTag = Regex("""^(v\d+\.\d+\.\d+)-(\d+)-g[0-9a-fA-F]+(?:-dirty)?$""")
    .matchEntire(describedVersion)
val baseVersion = describedTag?.groupValues?.get(1) ?: "v0.0.0"
val isExactTag = describedTag?.groupValues?.get(2)?.toIntOrNull() == 0
val commitHash = gitOutput(listOf("rev-parse", "--short=7", "HEAD")) ?: "unknown"
val displayBranch = branchName
    .replace(Regex("[^A-Za-z0-9._-]+"), "-")
    .trim('-')
    .take(40)
    .trimEnd('-')
    .ifBlank { "branch" }
val appVersionName = when {
    branchName == "master" || isGitHubTagBuild -> baseVersion
    // A locally checked-out tag is detached, but remains a release build.
    branchName == "detached" && isExactTag -> baseVersion
    else -> "$baseVersion-$displayBranch-$commitHash"
}

// Commit count is monotonic as commits are added/merged and avoids giving every
// development build between two release tags the same Android versionCode.
// Fall back to 1 for source archives or environments without git metadata.
val appVersionCode = gitOutput(listOf("rev-list", "--count", "HEAD"))
    ?.toIntOrNull()
    ?.coerceAtLeast(1)
    ?: 1

// Release signing: read secrets/keystore.properties (gitignored) if present, or
// RELEASE_* environment variables (CI). When neither is available the release
// build stays unsigned instead of failing, so a plain clone still assembles.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("secrets/keystore.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

fun signingValue(key: String, env: String): String? =
    keystoreProperties.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: System.getenv(env)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("storeFile", "RELEASE_STORE_FILE")
val releaseStorePassword = signingValue("storePassword", "RELEASE_STORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "RELEASE_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "RELEASE_KEY_PASSWORD")
val releaseSigningValues = mapOf(
    "storeFile" to releaseStoreFile,
    "storePassword" to releaseStorePassword,
    "keyAlias" to releaseKeyAlias,
    "keyPassword" to releaseKeyPassword
)
val hasReleaseSigningConfiguration = releaseSigningValues.values.any { it != null }

if (hasReleaseSigningConfiguration) {
    val missingValues = releaseSigningValues.filterValues { it == null }.keys
    if (missingValues.isNotEmpty()) {
        throw org.gradle.api.GradleException(
            "Incomplete release signing configuration. Missing: ${missingValues.joinToString()}. " +
                "Set all four values in secrets/keystore.properties or RELEASE_* environment variables."
        )
    }
    val configuredKeystore = rootProject.file(requireNotNull(releaseStoreFile))
    if (!configuredKeystore.isFile) {
        throw org.gradle.api.GradleException(
            "Release signing is configured, but the keystore file does not exist: $configuredKeystore"
        )
    }
}

android {
    namespace = "app.mangajisho"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "app.mangajisho"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Read by ModelRepository to decide whether a missing model can be
        // satisfied from assets (bundled dev build) or must be downloaded.
        buildConfigField("boolean", "MJ_BUNDLED_MODELS", bundleModels.toString())
        buildConfigField("String", "MJ_UPDATE_REPO", "\"$updateRepo\"")

        // libonnxruntime.so is large per ABI; arm64 covers all modern phones and
        // x86_64 covers the emulator. Revisit if 32-bit support is ever needed.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // Release publishes an arm64-only APK for phones plus a universal APK that
    // also runs on x86_64 emulators. Debug keeps a single universal
    // `app-debug.apk` (its split outputs are disabled below) so the existing
    // install/smoke-test workflow is unchanged.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }

    // Bundled dev builds only. Release builds never package model weights.
    sourceSets {
        getByName("debug") {
            if (bundleModels) {
                assets.srcDir(ocrModelsDir)
            }
        }
    }

    signingConfigs {
        if (hasReleaseSigningConfiguration) {
            create("release") {
                storeFile = rootProject.file(requireNotNull(releaseStoreFile))
                storePassword = requireNotNull(releaseStorePassword)
                keyAlias = requireNotNull(releaseKeyAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
    }

    buildTypes {
        debug {
            // Keep development installs alongside the release app so iteration
            // never needs to replace or uninstall the user's release package.
            applicationIdSuffix = ".dev"
        }
        release {
            if (hasReleaseSigningConfiguration) {
                signingConfig = signingConfigs.getByName("release")
            }
            optimization {
                // AGP 9.3+ enables R8 code shrinking/optimization and optimized
                // resource shrinking together. Keep rules live in src/main/keepRules.
                enable = true
            }
            buildConfigField("boolean", "MJ_BUNDLED_MODELS", "false")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Quantized ONNX weights are high-entropy; skip compression CPU/time.
    aaptOptions {
        noCompress += "onnx"
    }
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters
                .firstOrNull { it.filterType == FilterConfiguration.FilterType.ABI }
                ?.identifier
            if (variant.name == "debug") {
                // Keep the old single universal debug APK path/semantics.
                if (output.outputType == VariantOutputConfiguration.OutputType.UNIVERSAL) {
                    output.outputFileName.set("app-debug.apk")
                } else {
                    output.enabled.set(false)
                }
            } else if (abi == "x86_64") {
                // Release assets are arm64 + universal only.
                output.enabled.set(false)
            } else if (output.outputType == VariantOutputConfiguration.OutputType.UNIVERSAL) {
                output.outputFileName.set("MangaJisho-$appVersionName-universal.apk")
            } else if (abi == "arm64-v8a") {
                output.outputFileName.set("MangaJisho-$appVersionName-arm64-v8a.apk")
            }
        }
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
    // Handlebars template editor view (Settings -> Anki -> Handlebars) + the
    // appcompat theme it requires.
    implementation(libs.androidx.appcompat)
    implementation(libs.codeview)
    // Custom theme (Settings -> Appearance): M3 scheme generation from a seed
    // colour + the HSV picker used to choose that seed.
    implementation(libs.material.color.utilities)
    implementation(libs.colorpicker.compose)
    // Parse and sanitize imported Anki field HTML before rendering it in a WebView.
    implementation(libs.jsoup)
    implementation(libs.commonmark)
    // Camera still capture (OCR tab): photograph a page, OCR the blocks.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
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
