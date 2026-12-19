import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun propOrEnv(propKey: String, envKey: String): String? =
    (localProps.getProperty(propKey) ?: System.getenv(envKey))?.takeIf { it.isNotBlank() }

val releaseKeystorePath = propOrEnv("scrollix.keystore.path", "SCROLLIX_KEYSTORE_PATH")
val releaseKeystorePassword = propOrEnv("scrollix.keystore.password", "SCROLLIX_KEYSTORE_PASSWORD")
val releaseKeyAlias = propOrEnv("scrollix.key.alias", "SCROLLIX_KEY_ALIAS")
val releaseKeyPassword = propOrEnv("scrollix.key.password", "SCROLLIX_KEY_PASSWORD")

val hasReleaseSigning = releaseKeystorePath != null &&
    file(releaseKeystorePath).exists() &&
    releaseKeystorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

if (!hasReleaseSigning) {
    logger.warn("Scrollix release keystore not configured in local.properties or environment variables; falling back to debug signing for local release builds.")
}

android {
    namespace = "com.scrollix.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.scrollix.app"
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("releaseCustom") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            resValue("string", "app_name", "Scrollix Debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            resValue("string", "app_name", "Scrollix")
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("releaseCustom")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:database"))
    implementation(project(":core:domain"))
    implementation(project(":core:data"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.ext.compiler)

    implementation(libs.work.runtime.ktx)
    implementation(libs.biometric)

    testImplementation(libs.junit)
    testImplementation(libs.mockito.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.work.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

val verifyReleaseNoSpike by tasks.registering {
    group = "verification"
    description = "Fails if release merged manifest or R8 mapping contains spike classes or debug warning logic."
    dependsOn("processReleaseMainManifest", "minifyReleaseWithR8")
    doLast {
        val releaseManifest = layout.buildDirectory
            .file("intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml")
            .get()
            .asFile
        check(releaseManifest.exists()) { "Missing release merged manifest: ${releaseManifest.absolutePath}" }
        val text = releaseManifest.readText()
        val forbidden = listOf("com.scrollix.app.spike", "SpikeAccessibilityService", "SpikeScreen", "DebugSpikeActivity")
        forbidden.forEach { token ->
            check(!text.contains(token)) {
                "Release merged manifest contains forbidden debug-spike reference: $token"
            }
        }
        val mapping = layout.buildDirectory
            .file("outputs/mapping/release/mapping.txt")
            .get()
            .asFile
        if (mapping.exists()) {
            val mapText = mapping.readText()
            forbidden.forEach { token ->
                check(!mapText.contains(token)) {
                    "Release R8 mapping contains forbidden debug-spike class: $token"
                }
            }
            check(!mapText.contains("warningIfBothEnabled")) {
                "Release R8 mapping contains debug-only warning logic: warningIfBothEnabled"
            }
        }
        val dexDir = layout.buildDirectory.dir("intermediates/dex/release/minifyReleaseWithR8").get().asFile
        if (dexDir.exists()) {
            dexDir.walkTopDown().filter { it.isFile && it.extension == "dex" }.forEach { dexFile ->
                val bytesText = dexFile.readBytes().toString(Charsets.ISO_8859_1)
                forbidden.forEach { token ->
                    check(!bytesText.contains(token)) {
                        "Release DEX ${dexFile.name} contains forbidden debug-spike string: $token"
                    }
                }
                check(!bytesText.contains("warningIfBothEnabled")) {
                    "Release DEX ${dexFile.name} contains debug-only warning logic: warningIfBothEnabled"
                }
            }
        }
    }
}

tasks.configureEach {
    if (name == "testDebugUnitTest" || name == "testReleaseUnitTest") {
        dependsOn("processReleaseMainManifest", "processDebugMainManifest")
    }
    if (name == "check") {
        dependsOn(verifyReleaseNoSpike)
    }
}
