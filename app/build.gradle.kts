import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseSigningFile = providers.gradleProperty("butterplayerSigningProperties").orNull
    ?.let { rootProject.file(it).canonicalFile }

// Debug builds can use machine-local update fixtures. Release builds override both URLs
// with the production feed so local.properties cannot redirect a signed release.
val updateSourceProperties = Properties().also { properties ->
    rootProject.file("local.properties").takeIf(File::exists)?.inputStream()?.use(properties::load)
}

private fun updateSourceUrl(property: String): String =
    updateSourceProperties.getProperty(property).orEmpty().trim().replace("\\", "/").replace("\"", "")

val updateApiUrl = updateSourceUrl("butterplayerUpdateApiUrl")
val updateReleasesPageUrl = updateSourceUrl("butterplayerUpdateReleasesUrl")

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

android {
    namespace = "ir.navid.butterplayer"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "ir.navid.butterplayer"
        minSdk = 29
        targetSdk = 36
        // Version overrides let updater tests build fixtures with newer versions.
        versionCode = (project.findProperty("butterplayerVersionCode") as? String)?.toIntOrNull() ?: 4
        versionName = (project.findProperty("butterplayerVersionName") as? String) ?: "1.1.0"
        buildConfigField("String", "UPDATE_API_URL", "\"$updateApiUrl\"")
        buildConfigField("String", "UPDATE_RELEASES_PAGE_URL", "\"$updateReleasesPageUrl\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    val officialSigning = releaseSigningFile?.let { file ->
        val properties = Properties().also { file.inputStream().use(it::load) }
        signingConfigs.create("release") {
            fun requiredProperty(name: String): String =
                requireNotNull(properties.getProperty(name)?.takeIf(String::isNotBlank)) {
                    "Missing $name in Butter Player release signing properties."
                }

            storeFile = file.parentFile.resolve(requiredProperty("storeFile"))
            storePassword = requiredProperty("storePassword")
            keyAlias = requiredProperty("keyAlias")
            keyPassword = requiredProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            // Side-by-side dev variant: distinct application ID and a debug-only launcher
            // label (see app/src/debug/res/values/strings.xml) keep it installable next to
            // the release app. Release identity, name, and signing stay untouched.
            applicationIdSuffix = ".dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = officialSigning
            buildConfigField(
                "String", "UPDATE_API_URL",
                "\"https://api.github.com/repos/navidesma/butter-player/releases/latest\"",
            )
            buildConfigField(
                "String", "UPDATE_RELEASES_PAGE_URL",
                "\"https://github.com/navidesma/butter-player/releases\"",
            )
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions {
        unitTests {
            // Media3 timestamps playback failures with SystemClock; JVM tests only need default values.
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.media3:media3-exoplayer:1.10.1")
    implementation("androidx.media3:media3-session:1.10.1")
    implementation("androidx.media3:media3-ui:1.10.1")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")

    testImplementation("junit:junit:4.13.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
