plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val googleServicesFile = file("google-services.json")
val hasValidGoogleServices: Boolean = googleServicesFile.isFile && googleServicesFile.length() > 0L && runCatching {
    val parsed = groovy.json.JsonSlurper().parse(googleServicesFile) as? Map<*, *> ?: return@runCatching false
    val projectInfo = parsed["project_info"] as? Map<*, *> ?: return@runCatching false
    val projectId = (projectInfo["project_id"] as? String).orEmpty().trim()
    val clients = parsed["client"] as? List<*> ?: return@runCatching false
    projectId.isNotBlank() &&
        !projectId.equals("remixed-project-id", ignoreCase = true) &&
        clients.any { entry ->
            val clientInfo = (entry as? Map<*, *>)?.get("client_info") as? Map<*, *>
            val androidInfo = clientInfo?.get("android_client_info") as? Map<*, *>
            (androidInfo?.get("package_name") as? String) == "com.aistudio.doctordoom.xvrktm"
        }
}.getOrDefault(false)

if (hasValidGoogleServices) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
} else {
    logger.lifecycle("DOOM build: valid app/google-services.json not found — skipping Google Services plugin; optional Firebase Gemini fallback will report unavailable.")
}

android {
    namespace = "com.example"
    compileSdk = 36

    val reqProdSigning = (System.getenv("DOOM_REQUIRE_PRODUCTION_SIGNING")
        ?: project.findProperty("DOOM_REQUIRE_PRODUCTION_SIGNING") as? String)
        ?.equals("true", ignoreCase = true) == true

    val resolvedVersionCode = (System.getenv("DOOM_VERSION_CODE")
        ?: project.findProperty("DOOM_VERSION_CODE") as? String)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { raw ->
            raw.toIntOrNull()?.takeIf { it > 0 }
                ?: throw GradleException("Invalid DOOM_VERSION_CODE '$raw'. Must be a positive integer.")
        }
        ?: if (reqProdSigning) {
            throw GradleException("DOOM_VERSION_CODE must be explicitly supplied when DOOM_REQUIRE_PRODUCTION_SIGNING=true.")
        } else {
            1
        }

    val resolvedVersionName = (System.getenv("DOOM_VERSION_NAME")
        ?: project.findProperty("DOOM_VERSION_NAME") as? String)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: if (reqProdSigning) {
            throw GradleException("DOOM_VERSION_NAME must be explicitly supplied when DOOM_REQUIRE_PRODUCTION_SIGNING=true.")
        } else {
            "1.0.0"
        }

    if (!Regex("^\\d+\\.\\d+\\.\\d+$").matches(resolvedVersionName)) {
        throw GradleException("Invalid DOOM_VERSION_NAME '$resolvedVersionName'. Expected MAJOR.MINOR.PATCH.")
    }

    val rawTrustedCert = (System.getenv("ANDROID_SIGNING_CERT_SHA256")
        ?: project.findProperty("ANDROID_SIGNING_CERT_SHA256") as? String)
        ?.replace(Regex("[:\\s-]"), "")
        ?.lowercase()
        .orEmpty()

    val trustedProductionCertSha256 = if (Regex("^[0-9a-f]{64}$").matches(rawTrustedCert)) {
        rawTrustedCert
    } else if (rawTrustedCert.isNotEmpty()) {
        throw GradleException("Invalid ANDROID_SIGNING_CERT_SHA256 format. Expected 64 hex characters.")
    } else {
        ""
    }

    defaultConfig {
        applicationId = "com.aistudio.doctordoom.xvrktm"
        minSdk = 24
        targetSdk = 36
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
        buildConfigField("String", "TRUSTED_PRODUCTION_CERT_SHA256", "\"$trustedProductionCertSha256\"")
        buildConfigField("boolean", "FIREBASE_CONFIGURED", hasValidGoogleServices.toString())
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("releaseConfig") {
            val ksPath = System.getenv("ANDROID_KEYSTORE_PATH") ?: project.findProperty("ANDROID_KEYSTORE_PATH") as? String
            val ksPass = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: project.findProperty("ANDROID_KEYSTORE_PASSWORD") as? String
            val kAlias = System.getenv("ANDROID_KEY_ALIAS") ?: project.findProperty("ANDROID_KEY_ALIAS") as? String
            val kPass = System.getenv("ANDROID_KEY_PASSWORD") ?: project.findProperty("ANDROID_KEY_PASSWORD") as? String

            val anyProvided = !ksPath.isNullOrBlank() || !ksPass.isNullOrBlank() || !kAlias.isNullOrBlank() || !kPass.isNullOrBlank()
            if (anyProvided || reqProdSigning) {
                if (ksPath.isNullOrBlank() || ksPass.isNullOrBlank() || kAlias.isNullOrBlank() || kPass.isNullOrBlank()) {
                    throw GradleException("Production release signing requested, but credentials are incomplete. Ensure ANDROID_KEYSTORE_PATH, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, and ANDROID_KEY_PASSWORD are all set.")
                }
                val ksFile = file(ksPath)
                if (!ksFile.exists() || !ksFile.isFile || ksFile.length() == 0L) {
                    throw GradleException("Production keystore file does not exist or is empty at configured ANDROID_KEYSTORE_PATH.")
                }
                storeFile = ksFile
                storePassword = ksPass
                keyAlias = kAlias
                keyPassword = kPass
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = false
            val ksPath = System.getenv("ANDROID_KEYSTORE_PATH") ?: project.findProperty("ANDROID_KEYSTORE_PATH") as? String
            signingConfig = when {
                reqProdSigning -> signingConfigs.getByName("releaseConfig")
                !ksPath.isNullOrBlank() -> signingConfigs.getByName("releaseConfig")
                else -> null
            }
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
        jniLibs {
            useLegacyPackaging = false
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.litertlm.android)
    implementation(libs.litert.ynnpack)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.ai)
    implementation(libs.firebase.appcheck.recaptcha)
    implementation(libs.firebase.appcheck.debug)

    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
}
