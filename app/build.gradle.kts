import java.util.Properties
import org.gradle.api.GradleException
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

data class PureTubeSemVer(val major: Int, val minor: Int, val patch: Int) {
    fun toVersionName(): String = "$major.$minor.$patch"
    fun toVersionCode(): Int = major * 10000 + minor * 100 + patch
}

fun parsePureTubeSemVer(raw: String): PureTubeSemVer {
    val cleaned = raw.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('-')
        .substringBefore('+')
        .trim()
    val parts = cleaned.split('.')
    if (parts.size != 3) {
        throw GradleException("Invalid semantic version '$raw' (expected MAJOR.MINOR.PATCH).")
    }
    val major = parts[0].toIntOrNull()
        ?: throw GradleException("Invalid MAJOR segment in version '$raw'.")
    val minor = parts[1].toIntOrNull()
        ?: throw GradleException("Invalid MINOR segment in version '$raw'.")
    val patch = parts[2].toIntOrNull()
        ?: throw GradleException("Invalid PATCH segment in version '$raw'.")
    if (major < 0 || minor !in 0..99 || patch !in 0..99) {
        throw GradleException(
            "Version '$raw' out of supported bounds (major >= 0, minor 0..99, patch 0..99)."
        )
    }
    return PureTubeSemVer(major, minor, patch)
}

fun rollNextPureTubeVersion(current: PureTubeSemVer): PureTubeSemVer {
    return if (current.patch >= 15) {
        if (current.minor >= 9) {
            PureTubeSemVer(current.major + 1, 0, 0)
        } else {
            PureTubeSemVer(current.major, current.minor + 1, 0)
        }
    } else {
        PureTubeSemVer(current.major, current.minor, current.patch + 1)
    }
}

fun isPureTubeVersionNewer(remoteRaw: String, currentRaw: String): Boolean {
    val remote = parsePureTubeSemVer(remoteRaw)
    val current = parsePureTubeSemVer(currentRaw)
    if (remote.major != current.major) return remote.major > current.major
    if (remote.minor != current.minor) return remote.minor > current.minor
    return remote.patch > current.patch
}

// Single fallback base version (overridden in CI via `-PappVersionName=MAJOR.MINOR.PATCH`)
val defaultVersionName = "1.0.11"
val requestedVersionName = providers.gradleProperty("appVersionName").orNull?.trim()
    ?.takeIf { it.isNotEmpty() }
val resolvedSemVer = parsePureTubeSemVer(requestedVersionName ?: defaultVersionName)
val resolvedVersionName = resolvedSemVer.toVersionName()
val resolvedVersionCode = resolvedSemVer.toVersionCode()

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use(::load)
    }
}

android {
    namespace = "com.puretube.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.puretube.app"
        minSdk = 26
        targetSdk = 35
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val storeFilePath = keystoreProps.getProperty("storeFile")
                ?: System.getenv("KEYSTORE_FILE")
                ?: "puretube-signing.jks"
            val resolvedStoreFile = rootProject.file(storeFilePath)
            val resolvedStorePassword = keystoreProps.getProperty("storePassword")
                ?: System.getenv("KEYSTORE_PASSWORD")
            val resolvedKeyAlias = keystoreProps.getProperty("keyAlias")
                ?: System.getenv("KEY_ALIAS")
            val resolvedKeyPassword = keystoreProps.getProperty("keyPassword")
                ?: System.getenv("KEY_PASSWORD")

            if (resolvedStoreFile.exists() &&
                !resolvedStorePassword.isNullOrBlank() &&
                !resolvedKeyAlias.isNullOrBlank() &&
                !resolvedKeyPassword.isNullOrBlank()
            ) {
                storeFile = resolvedStoreFile
                storePassword = resolvedStorePassword
                keyAlias = resolvedKeyAlias
                keyPassword = resolvedKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1"
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)

    implementation(libs.coil.compose)
    implementation(libs.newpipe.extractor)
    implementation(libs.okhttp)
}

tasks.register("printNextVersion") {
    group = "versioning"
    description = "Prints the next PureTube semantic version using PATCH>=15 and MINOR>=9 rollover."
    val baseVersionInput = providers.gradleProperty("baseVersion").orNull?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: resolvedVersionName
    doLast {
        val next = rollNextPureTubeVersion(parsePureTubeSemVer(baseVersionInput))
        println(next.toVersionName())
    }
}

tasks.register("printVersionCode") {
    group = "versioning"
    description = "Prints the monotonic Android versionCode for -PappVersionName (or default version)."
    val versionInput = resolvedVersionName
    doLast {
        println(parsePureTubeSemVer(versionInput).toVersionCode())
    }
}

tasks.register("verifyVersionRollover") {
    group = "verification"
    description = "Verifies Auto Semantic Rollover boundaries, monotonic versionCode, and comparison order."
    doLast {
        val cases = listOf(
            "1.0.9" to "1.0.10",
            "1.0.14" to "1.0.15",
            "1.0.15" to "1.1.0",
            "1.1.15" to "1.2.0",
            "1.9.15" to "2.0.0"
        )
        for ((input, expected) in cases) {
            val current = parsePureTubeSemVer(input)
            val actual = rollNextPureTubeVersion(current)
            if (actual.toVersionName() != expected) {
                throw GradleException(
                    "Rollover mismatch for $input: expected $expected, got ${actual.toVersionName()}"
                )
            }
            if (actual.toVersionCode() <= current.toVersionCode()) {
                throw GradleException(
                    "versionCode must increase monotonically: $input (${current.toVersionCode()}) -> ${actual.toVersionName()} (${actual.toVersionCode()})"
                )
            }
            if (!isPureTubeVersionNewer(actual.toVersionName(), input)) {
                throw GradleException("Expected ${actual.toVersionName()} > $input")
            }
            println(
                "$input (${current.toVersionCode()}) -> ${actual.toVersionName()} (${actual.toVersionCode()}) [OK]"
            )
        }
        val orderChecks = listOf(
            "1.0.10" to "1.0.9",
            "1.0.15" to "1.0.9",
            "1.1.0" to "1.0.15",
            "2.0.0" to "1.9.15"
        )
        for ((newer, older) in orderChecks) {
            if (!isPureTubeVersionNewer(newer, older)) {
                throw GradleException("Comparison failed: expected $newer > $older")
            }
            if (isPureTubeVersionNewer(older, newer)) {
                throw GradleException("Comparison failed: expected $older < $newer")
            }
        }
        println("ALL_VERSION_CHECKS_PASSED")
    }
}
