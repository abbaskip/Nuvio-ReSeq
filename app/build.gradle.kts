plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sentry.android.gradle)
}

import com.android.build.gradle.internal.tasks.CompileArtProfileTask
import com.android.build.gradle.internal.tasks.L8DexDesugarLibTask
import java.io.File
import java.util.Properties
import groovy.json.JsonSlurper
import java.net.URI
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.StandardCopyOption

abstract class WriteReleaseRevision : DefaultTask() {
    @get:Input abstract val revision: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun write() {
        val sha = revision.get()
        require(sha.matches(Regex("[a-f0-9]{40}"))) { "Expected a full release Git revision" }
        val asset = outputDirectory.file("reseq-source-revision.txt").get().asFile
        asset.parentFile.mkdirs()
        asset.writeText(sha + "\n")
    }
}

// Copies the per-API dex metadata (.dm) files AGP builds next to the binary ART profile into the APK's assets, so the
// in-app updater can install the next version together with its profile and have it compiled at install time.
abstract class EmbedUpdateDexMetadataTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val dexMetadataDirectory: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun embed() {
        val target = outputDirectory.get().asFile.resolve("updater_dm")
        target.deleteRecursively()
        target.mkdirs()
        val source = dexMetadataDirectory.files.firstOrNull { it.resolve("dex-metadata-map.properties").exists() } ?: return
        val apiToFile = Properties().apply { source.resolve("dex-metadata-map.properties").inputStream().use(::load) }
        // Written by hand instead of Properties.store, which adds a timestamp and would make the APK non-reproducible.
        val indexLines = apiToFile.stringPropertyNames().sortedBy { it.toInt() }.map { api ->
            val relativePath = apiToFile.getProperty(api)
            val fileName = relativePath.substringBefore('/') + ".dm"
            source.resolve(relativePath).copyTo(target.resolve(fileName), overwrite = true)
            "$api=$fileName"
        }
        target.resolve("index.properties").writeText(indexLines.joinToString("\n", postfix = "\n"))
    }
}

fun parseBooleanProperty(value: String?): Boolean {
    val normalized = value?.trim()?.lowercase() ?: return false
    return normalized == "1" || normalized == "true" || normalized == "yes" || normalized == "on"
}

fun resolveProperty(dev: Properties, local: Properties, key: String, fallback: String = ""): String {
    return dev.getProperty(key)?.trim()?.takeIf { it.isNotBlank() }
        ?: local.getProperty(key)?.trim()?.takeIf { it.isNotBlank() }
        ?: fallback
}

fun buildConfigString(value: String): String {
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

fun cmakePath(path: String): String {
    if (path.isBlank()) return ""
    val file = File(path)
    val resolved = if (file.isAbsolute) file else rootProject.file(path)
    return resolved.absolutePath.replace("\\", "/")
}

val stabilityFixtures = providers.gradleProperty("stabilityFixtures").orNull == "true"
val localBetaNumber = providers.gradleProperty("localBetaNumber").orNull?.also { require(it.matches(Regex("[1-9][0-9]*"))) }
val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (!stabilityFixtures && localPropertiesFile.exists()) {
        load(localPropertiesFile.inputStream())
    }
}

if (stabilityFixtures) {
    localProperties.setProperty("NUVIO_SUPABASE_URL", "http://127.0.0.1:38791")
    localProperties.setProperty("NUVIO_SUPABASE_ANON_KEY", "stability-fixture-not-a-credential")
    localProperties.setProperty("TRAKT_API_URL", "http://127.0.0.1:38791/trakt/")
    localProperties.setProperty("TRAKT_CLIENT_ID", "stability-fixture")
    localProperties.setProperty("SPORTS_BASE_FEED_URL", "http://127.0.0.1:38791/sports")
}

val devProperties = Properties().apply {
    val devPropertiesFile = rootProject.file("local.dev.properties")
    if (!stabilityFixtures && devPropertiesFile.exists()) {
        load(devPropertiesFile.inputStream())
    }
}

val enableDoviNative = parseBooleanProperty(
    resolveProperty(devProperties, localProperties, "DOVI_NATIVE_ENABLED", "true")
)
val doviExtractorHookReady = parseBooleanProperty(
    resolveProperty(devProperties, localProperties, "DOVI_EXTRACTOR_HOOK_READY", "true")
)
val doviEnableRealLink = parseBooleanProperty(
    resolveProperty(devProperties, localProperties, "DOVI_ENABLE_REAL_LINK", "true")
)
val doviStaticLibPath = resolveProperty(devProperties, localProperties, "DOVI_LIBDOVI_STATIC_LIB")
val doviIncludeDirPath = resolveProperty(devProperties, localProperties, "DOVI_LIBDOVI_INCLUDE_DIR")
val doviPrebuiltRootPath = resolveProperty(devProperties, localProperties, "DOVI_LIBDOVI_PREBUILT_ROOT")
val sponsorNames = resolveProperty(devProperties, localProperties, "SPONSOR_NAMES", "ragmehos.")
val sentryDsn = providers.environmentVariable("SENTRY_DSN").orNull?.trim()?.takeIf { it.isNotBlank() }
    ?: resolveProperty(devProperties, localProperties, "SENTRY_DSN")
val sentryAuthToken = providers.environmentVariable("SENTRY_AUTH_TOKEN").orNull?.trim()?.takeIf { it.isNotBlank() }
    ?: resolveProperty(devProperties, localProperties, "SENTRY_AUTH_TOKEN").takeIf { it.isNotBlank() }
val sentryOrg = providers.environmentVariable("SENTRY_ORG").orNull?.trim()?.takeIf { it.isNotBlank() }
    ?: resolveProperty(devProperties, localProperties, "SENTRY_ORG").takeIf { it.isNotBlank() }
val sentryProject = providers.environmentVariable("SENTRY_PROJECT").orNull?.trim()?.takeIf { it.isNotBlank() }
    ?: resolveProperty(devProperties, localProperties, "SENTRY_PROJECT").takeIf { it.isNotBlank() }
val sentryMappingUploadEnabled = sentryAuthToken != null && sentryOrg != null && sentryProject != null

fun env(name: String): String? = providers.environmentVariable(name).orNull

fun truthy(value: String?): Boolean {
    return value.equals("true", ignoreCase = true) ||
        value.equals("1", ignoreCase = true) ||
        value.equals("yes", ignoreCase = true)
}

val buildingAppBundle = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
val useDebugReleaseSigning = env("CI_USE_DEBUG_SIGNING").equals("true", ignoreCase = true)
val useLocalFfmpegDecoder = truthy(
    providers.gradleProperty("useLocalFfmpegDecoder").orNull
        ?: env("USE_LOCAL_FFMPEG_DECODER")
        ?: localProperties.getProperty("USE_LOCAL_FFMPEG_DECODER")
)
val releaseStoreFilePath = env("NUVIO_RELEASE_STORE_FILE")
    ?: localProperties.getProperty("NUVIO_RELEASE_STORE_FILE")
val releaseKeyAliasValue = env("NUVIO_RELEASE_KEY_ALIAS")
    ?: localProperties.getProperty("NUVIO_RELEASE_KEY_ALIAS", "nuvioreseq")
val releaseKeyPasswordValue = env("NUVIO_RELEASE_KEY_PASSWORD")
    ?: localProperties.getProperty("NUVIO_RELEASE_KEY_PASSWORD")
val releaseStorePasswordValue = env("NUVIO_RELEASE_STORE_PASSWORD")
    ?: localProperties.getProperty("NUVIO_RELEASE_STORE_PASSWORD")
val legacySimklClient = env("RESEQ_SIMKL_CLIENT_ID") ?: resolveProperty(devProperties, localProperties, "SIMKL_CLIENT_ID")
val deviceSimklClient = env("RESEQ_SIMKL_V2_CLIENT_ID").orEmpty()

// Keep only fingerprints in task inputs and diagnostics. Each client has a separate role.
val approvedSimkl = JsonSlurper().parseText(providers.fileContents(
    rootProject.layout.projectDirectory.file("automation/release-tracker-fingerprints.json")
).asText.get()) as Map<*, *>
fun registrationFingerprint(value: String) = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
val releaseSimklInputs = listOf("SIMKL_CLIENT_ID" to legacySimklClient, "SIMKL_V2_CLIENT_ID" to deviceSimklClient)
    .associate { (name, value) -> name to (registrationFingerprint(value) == approvedSimkl[name]) }
val checkSimklRelease = tasks.register("checkSimklReleaseRegistrations") {
    inputs.properties(releaseSimklInputs)
    doLast {
        val missing = inputs.properties.filterValues { it != true }.keys
        check(missing.isEmpty()) {
            "Incorrect release registration for ${missing.joinToString()}. Build with scripts/release_build_inputs.py build and --reference-apk."
        }
    }
}

android {
    namespace = "com.nuvio.tv"
    compileSdk = 36
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "io.github.abbaskip.nuvioreseq"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 24
        targetSdk = 36
        buildConfigField("boolean", "STABILITY_FIXTURES", stabilityFixtures.toString())
        versionCode = 10147
        versionName = "2.7.0" + (localBetaNumber?.let { "+local.$it" } ?: "")

        buildConfigField("String", "PARENTAL_GUIDE_API_URL", "\"${localProperties.getProperty("PARENTAL_GUIDE_API_URL", "")}\"")
        buildConfigField("String", "INTRODB_API_URL", "\"${localProperties.getProperty("INTRODB_API_URL", "")}\"")
        buildConfigField("String", "TRAILER_API_URL", "\"${localProperties.getProperty("TRAILER_API_URL", "")}\"")
        buildConfigField("String", "IMDB_RATINGS_API_BASE_URL", "\"${localProperties.getProperty("IMDB_RATINGS_API_BASE_URL", "")}\"")
        buildConfigField("String", "SPORTS_BASE_FEED_URL", buildConfigString(
            providers.environmentVariable("NUVIO_SPORTS_BASE_FEED_URL").orNull
                ?: resolveProperty(devProperties, localProperties, "SPORTS_BASE_FEED_URL").ifBlank { "https://abbaskip.github.io/Nuvio-ReSeq/sports-base.json" }
        ))
        buildConfigField("String", "TRAKT_CLIENT_ID", buildConfigString(if (stabilityFixtures) "stability-fixture" else providers.environmentVariable("RESEQ_TRAKT_CLIENT_ID").orNull.orEmpty()))
        buildConfigField("String", "TRAKT_API_URL", "\"${localProperties.getProperty("TRAKT_API_URL", "https://api.trakt.tv/")}\"")
        buildConfigField("String", "TRAKT_REDIRECT_URI", "\"${localProperties.getProperty("TRAKT_REDIRECT_URI", "urn:ietf:wg:oauth:2.0:oob")}\"")
        buildConfigField("String", "SIMKL_CLIENT_ID", buildConfigString(legacySimklClient))
        buildConfigField("String", "SIMKL_V2_CLIENT_ID", buildConfigString(if (stabilityFixtures) "" else deviceSimklClient))
        buildConfigField("String", "SIMKL_APP_NAME", buildConfigString(resolveProperty(devProperties, localProperties, "SIMKL_APP_NAME", "nuvio")))
        buildConfigField("String", "MDBLIST_CLIENT_ID", buildConfigString(if (stabilityFixtures) "" else providers.environmentVariable("RESEQ_MDBLIST_CLIENT_ID").orNull.orEmpty()))
        buildConfigField("String", "TMDB_API_KEY", "\"${localProperties.getProperty("TMDB_API_KEY", "")}\"")
        buildConfigField("String", "TV_LOGIN_WEB_BASE_URL", "\"${localProperties.getProperty("TV_LOGIN_WEB_BASE_URL", "https://nuvio.tv/tv-login")}\"")
        buildConfigField("String", "DEVICE_LOGIN_WEB_BASE_URL", "\"${localProperties.getProperty("DEVICE_LOGIN_WEB_BASE_URL", "https://nuvio.tv/link")}\"")
        buildConfigField("boolean", "DOVI_NATIVE_ENABLED", enableDoviNative.toString())
        buildConfigField("boolean", "DOVI_EXTRACTOR_HOOK_READY", doviExtractorHookReady.toString())
        externalNativeBuild.cmake.arguments("-DNUVIO_BUILD_DOVI=" + if (enableDoviNative) "ON" else "OFF")
        if (enableDoviNative) {
            externalNativeBuild {
                cmake {
                    arguments(
                        "-DDOVI_ENABLE_LIBDOVI=${if (doviEnableRealLink) "ON" else "OFF"}",
                        "-DDOVI_LIBDOVI_STATIC_LIB=${cmakePath(doviStaticLibPath)}",
                        "-DDOVI_LIBDOVI_INCLUDE_DIR=${cmakePath(doviIncludeDirPath)}",
                        "-DDOVI_LIBDOVI_PREBUILT_ROOT=${cmakePath(doviPrebuiltRootPath)}"
                    )
                }
            }
        }
        buildConfigField("String", "SUPPORTERS_API_BASE_URL", buildConfigString(localProperties.getProperty("SUPPORTERS_API_BASE_URL", "https://nuvio.tv/")))
        buildConfigField("String", "SUPPORT_URL", buildConfigString(localProperties.getProperty("SUPPORT_URL", "https://nuvio.tv/support")))
        buildConfigField("String", "AVATAR_PUBLIC_BASE_URL", "\"${localProperties.getProperty("AVATAR_PUBLIC_BASE_URL", "")}\"")
        buildConfigField("String", "UNIQUE_CONTRIBUTIONS_BASE_URL", "\"${localProperties.getProperty("UNIQUE_CONTRIBUTIONS_BASE_URL", "")}\"")
        buildConfigField("String", "PLAYBACK_REPORTS_BASE_URL", buildConfigString(localProperties.getProperty("PLAYBACK_REPORTS_BASE_URL", "")))
        buildConfigField("String", "PREMIUMIZE_CLIENT_ID", "\"${localProperties.getProperty("PREMIUMIZE_CLIENT_ID", "")}\"")
        buildConfigField("String", "SPONSOR_NAMES", buildConfigString(sponsorNames))
        buildConfigField("String", "SENTRY_DSN", buildConfigString(sentryDsn))

        // In-app updater (GitHub Releases)
        buildConfigField("String", "GOOGLE_DRIVE_CLIENT_ID", buildConfigString(resolveProperty(devProperties, localProperties, "GOOGLE_DRIVE_CLIENT_ID", System.getenv("GOOGLE_DRIVE_CLIENT_ID") ?: "")))
        buildConfigField("String", "GOOGLE_DRIVE_CLIENT_SECRET", buildConfigString(resolveProperty(devProperties, localProperties, "GOOGLE_DRIVE_CLIENT_SECRET", System.getenv("GOOGLE_DRIVE_CLIENT_SECRET") ?: "")))
        buildConfigField("String", "GITHUB_OWNER", "\"abbaskip\"")
        buildConfigField("String", "GITHUB_REPO", "\"Nuvio-ReSeq\"")
    }

    flavorDimensions += "distribution"
    productFlavors {
        val full = create("full") {
            proguardFile("proguard-cloudstream-settings.pro")
            dimension = "distribution"
            buildConfigField("boolean", "FEATURE_PLUGINS_ENABLED", "true")
            buildConfigField("boolean", "FEATURE_IN_APP_UPDATES_ENABLED", "true")
            buildConfigField("boolean", "FEATURE_IN_APP_TRAILERS_ENABLED", "true")
            buildConfigField("boolean", "FEATURE_EXTERNAL_TRAILERS_ENABLED", "true")
            buildConfigField("boolean", "FEATURE_EXTERNAL_PLAYBACK_KEEP_ALIVE_ENABLED", "true")
            buildConfigField("boolean", "FEATURE_CUSTOM_SERVER_CONNECTIONS_ENABLED", "true")
        }
        create("mobile") {
            initWith(full)
            applicationId = "io.github.abbaskip.nuvioreseq.mobile"
            versionCode = 67
            versionName = "2.7.0"
            buildConfigField("boolean", "FEATURE_IN_APP_UPDATES_ENABLED", "true")
        }
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    signingConfigs {
        create("release") {
            keyAlias = releaseKeyAliasValue
            keyPassword = releaseKeyPasswordValue
            storeFile = releaseStoreFilePath?.let(::file)
            storePassword = releaseStorePasswordValue
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = true
            isMinifyEnabled = false

            buildConfigField("boolean", "IS_DEBUG_BUILD", "true")
            buildConfigField("String", "SENTRY_ENVIRONMENT", buildConfigString("debug"))

            // Dev environment (from local.dev.properties)
            buildConfigField("String", "SUPABASE_URL", buildConfigString(resolveProperty(devProperties, localProperties, "NUVIO_SUPABASE_URL")))
            buildConfigField("String", "SUPABASE_ANON_KEY", buildConfigString(resolveProperty(devProperties, localProperties, "NUVIO_SUPABASE_ANON_KEY")))
            buildConfigField("String", "SUPABASE_FALLBACK_URL", buildConfigString(resolveProperty(devProperties, localProperties, "NUVIO_SUPABASE_FALLBACK_URL")))
            buildConfigField("String", "TV_LOGIN_WEB_BASE_URL", "\"${devProperties.getProperty("TV_LOGIN_WEB_BASE_URL", "https://nuvio.tv/tv-login")}\"")
            buildConfigField("String", "DEVICE_LOGIN_WEB_BASE_URL", "\"${devProperties.getProperty("DEVICE_LOGIN_WEB_BASE_URL", "https://nuvio.tv/link")}\"")
            buildConfigField("String", "PARENTAL_GUIDE_API_URL", "\"${devProperties.getProperty("PARENTAL_GUIDE_API_URL", "")}\"")
            buildConfigField("String", "INTRODB_API_URL", "\"${devProperties.getProperty("INTRODB_API_URL", "")}\"")
            buildConfigField("String", "TRAILER_API_URL", "\"${devProperties.getProperty("TRAILER_API_URL", "")}\"")
            buildConfigField("String", "IMDB_RATINGS_API_BASE_URL", "\"${devProperties.getProperty("IMDB_RATINGS_API_BASE_URL", "")}\"")
            buildConfigField("String", "SUPPORTERS_API_BASE_URL", buildConfigString(resolveProperty(devProperties, localProperties, "SUPPORTERS_API_BASE_URL", "https://nuvio.tv/")))
            buildConfigField("String", "SUPPORT_URL", buildConfigString(resolveProperty(devProperties, localProperties, "SUPPORT_URL", "https://nuvio.tv/support")))
            buildConfigField("String", "AVATAR_PUBLIC_BASE_URL", "\"${devProperties.getProperty("AVATAR_PUBLIC_BASE_URL", localProperties.getProperty("AVATAR_PUBLIC_BASE_URL", ""))}\"")
            buildConfigField("String", "UNIQUE_CONTRIBUTIONS_BASE_URL", "\"${devProperties.getProperty("UNIQUE_CONTRIBUTIONS_BASE_URL", localProperties.getProperty("UNIQUE_CONTRIBUTIONS_BASE_URL", ""))}\"")
            buildConfigField("String", "PLAYBACK_REPORTS_BASE_URL", buildConfigString(resolveProperty(devProperties, localProperties, "PLAYBACK_REPORTS_BASE_URL")))
            buildConfigField("String", "PREMIUMIZE_CLIENT_ID", "\"${devProperties.getProperty("PREMIUMIZE_CLIENT_ID", localProperties.getProperty("PREMIUMIZE_CLIENT_ID", ""))}\"")
            buildConfigField("String", "SPONSOR_NAMES", buildConfigString(sponsorNames))
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (useDebugReleaseSigning) {
                signingConfigs.getByName("debug")
            } else {
                signingConfigs.getByName("release")
            }

            buildConfigField("boolean", "IS_DEBUG_BUILD", "false")
            buildConfigField("String", "SENTRY_ENVIRONMENT", buildConfigString("production"))

            // Production environment (from local.properties)
            buildConfigField("String", "SUPABASE_URL", buildConfigString(localProperties.getProperty("NUVIO_SUPABASE_URL", "")))
            buildConfigField("String", "SUPABASE_ANON_KEY", buildConfigString(localProperties.getProperty("NUVIO_SUPABASE_ANON_KEY", "")))
            buildConfigField("String", "SUPABASE_FALLBACK_URL", buildConfigString(localProperties.getProperty("NUVIO_SUPABASE_FALLBACK_URL", "")))
            buildConfigField("String", "TV_LOGIN_WEB_BASE_URL", "\"${localProperties.getProperty("TV_LOGIN_WEB_BASE_URL", "https://nuvio.tv/tv-login")}\"")
            buildConfigField("String", "DEVICE_LOGIN_WEB_BASE_URL", "\"${localProperties.getProperty("DEVICE_LOGIN_WEB_BASE_URL", "https://nuvio.tv/link")}\"")
            buildConfigField("String", "PARENTAL_GUIDE_API_URL", "\"${localProperties.getProperty("PARENTAL_GUIDE_API_URL", "")}\"")
            buildConfigField("String", "INTRODB_API_URL", "\"${localProperties.getProperty("INTRODB_API_URL", "")}\"")
            buildConfigField("String", "TRAILER_API_URL", "\"${localProperties.getProperty("TRAILER_API_URL", "")}\"")
            buildConfigField("String", "IMDB_RATINGS_API_BASE_URL", "\"${localProperties.getProperty("IMDB_RATINGS_API_BASE_URL", "")}\"")
            buildConfigField("String", "SUPPORTERS_API_BASE_URL", buildConfigString(localProperties.getProperty("SUPPORTERS_API_BASE_URL", "https://nuvio.tv/")))
            buildConfigField("String", "SUPPORT_URL", buildConfigString(localProperties.getProperty("SUPPORT_URL", "https://nuvio.tv/support")))
            buildConfigField("String", "AVATAR_PUBLIC_BASE_URL", "\"${localProperties.getProperty("AVATAR_PUBLIC_BASE_URL", "")}\"")
            buildConfigField("String", "UNIQUE_CONTRIBUTIONS_BASE_URL", "\"${localProperties.getProperty("UNIQUE_CONTRIBUTIONS_BASE_URL", "")}\"")
            buildConfigField("String", "PLAYBACK_REPORTS_BASE_URL", buildConfigString(localProperties.getProperty("PLAYBACK_REPORTS_BASE_URL", "")))
            buildConfigField("String", "PREMIUMIZE_CLIENT_ID", "\"${localProperties.getProperty("PREMIUMIZE_CLIENT_ID", "")}\"")
            buildConfigField("String", "SPONSOR_NAMES", buildConfigString(sponsorNames))
        }
        create("benchmark") {
            initWith(buildTypes.getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField("boolean", "IS_DEBUG_BUILD", "true")
            buildConfigField("String", "SENTRY_ENVIRONMENT", buildConfigString("benchmark"))
            applicationIdSuffix = ".debug"
            matchingFallbacks += "release"
        }
    }

    splits {
        abi {
            isEnable = !buildingAppBundle
            reset()
            if (localBetaNumber != null) include("armeabi-v7a", "arm64-v8a")
            else include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = localBetaNumber == null
        }
    }

    bundle {
        language {
            // Keep all string resources in the
            // base install so bundle installs can switch languages at runtime.
            // https://developer.android.com/guide/app-bundle/configure-base
            enableSplit = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("mobile") {
            baselineProfiles.srcDir("src/mobile/baselineProfiles")
            java.srcDir("src/full/java")
            res.srcDir("src/full/res")
            assets.srcDir("src/full/assets")
        }
        if (stabilityFixtures) {
            for (fixtureBuild in listOf("benchmark", "debug")) {
                maybeCreate(fixtureBuild).apply {
                    java.srcDir("src/stabilityFixtures/java")
                    manifest.srcFile(if (fixtureBuild == "debug") "src/stabilityFixtures/debug/AndroidManifest.xml"
                        else "src/stabilityFixtures/AndroidManifest.xml")
                }
            }
        }

        // Accessible only to the shell on the dedicated profile producer and benchmark APKs.
        for (profileBuild in listOf("fullNonMinifiedRelease", "fullBenchmarkRelease")) {
            maybeCreate(profileBuild).apply {
                java.srcDir("src/profileFixtures/java")
                manifest.srcFile("src/profileFixtures/AndroidManifest.xml")
            }
        }
        getByName("main") {
            jniLibs.srcDirs("src/main/jniLibs")
            jniLibs.srcDir(layout.buildDirectory.dir("generated/usenet/jniLibs"))
            assets.srcDir(rootProject.file("native/usenet/licenses"))
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libnuvio_usenet.so"
            // Audio Sync uses the JNI API; these unused native APIs duplicate runtime code.
            excludes += listOf("lib/*/libsherpa-onnx-c-api.so", "lib/*/libsherpa-onnx-cxx-api.so")
            // Keep one consistent native set across dependencies.
            pickFirsts += listOf(
                "lib/*/libc++_shared.so",
                "lib/*/libavcodec.so",
                "lib/*/libavdevice.so",
                "lib/*/libavfilter.so",
                "lib/*/libavformat.so",
                "lib/*/libavutil.so",
                "lib/*/libswscale.so",
                "lib/*/libswresample.so"
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val preBuild = "pre${variant.name.replaceFirstChar { it.uppercase() }}Build"
        tasks.matching { it.name == preBuild }.configureEach { dependsOn(checkSimklRelease) }
        val head = providers.exec {
            workingDir(rootProject.projectDir)
            commandLine("git", "rev-parse", "--verify", "HEAD")
        }.standardOutput.asText.map { it.trim() }
        val stamp = tasks.register<WriteReleaseRevision>("write${variant.name.replaceFirstChar { it.uppercase() }}Revision") {
            revision.set(head)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(stamp, WriteReleaseRevision::outputDirectory)
    }
    onVariants(selector().withBuildType("debug").withFlavor("distribution" to "full")) { variant ->
        variant.applicationId.set("io.github.abbaskip.nuvioreseq.iptvdebug")
    }
    if (stabilityFixtures) {
        onVariants(selector().withBuildType("debug").withFlavor("distribution" to "mobile")) { variant ->
            variant.applicationId.set("io.github.abbaskip.nuvioreseq.mobile.debug")
        }
    }
    // Only the full flavor ships the in-app updater.
    onVariants(selector().withFlavor("distribution" to "full")) { variant ->
        // AGP makes no ART profile for debuggable variants, and ART ignores .dm files for them anyway.
        if (variant.debuggable) return@onVariants
        val variantName = variant.name.replaceFirstChar { it.uppercase() }
        val embedTask = tasks.register<EmbedUpdateDexMetadataTask>("embed${variantName}UpdateDexMetadata") {
            dexMetadataDirectory.from(provider {
                tasks.withType<CompileArtProfileTask>()
                    .matching { it.name == "compile${variantName}ArtProfile" }
                    .map { it.dexMetadataDirectory }
            })
        }
        variant.sources.assets?.addGeneratedSourceDirectory(embedTask, EmbedUpdateDexMetadataTask::outputDirectory)
    }
}

afterEvaluate {
    tasks.withType<L8DexDesugarLibTask>().configureEach {
        if (name.endsWith("AndroidTest")) {
            keepRulesConfigurations.add("-keep class j\$.** { *; }")
        }
    }
}

composeCompiler {
    // Enable Compose compiler metrics for performance analysis
    metricsDestination = layout.buildDirectory.dir("compose_metrics")
    reportsDestination = layout.buildDirectory.dir("compose_reports")
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_stability_config.conf"))
}

configurations.named("mobileImplementation") {
    extendsFrom(configurations.getByName("fullImplementation"))
}

// Globally exclude stock media3 modules — replaced by local :nuvio-exoplayer-engine module
configurations.all {
    // bcpkix 1.81 uses ranges for its two companion modules. Resolve the matching
    // release directly so a build doesn't need Maven Central's version listings.
    resolutionStrategy.eachDependency {
        if (requested.group == "org.bouncycastle" && requested.version == "[1.81,1.82)" &&
            (requested.name == "bcutil-jdk15to18" || requested.name == "bcprov-jdk15to18")) {
            useVersion("1.81")
        }
    }
    exclude(group = "androidx.media3", module = "media3-exoplayer")
    exclude(group = "androidx.media3", module = "media3-common")
    exclude(group = "androidx.media3", module = "media3-datasource")
    exclude(group = "androidx.media3", module = "media3-datasource-okhttp")
    exclude(group = "androidx.media3", module = "media3-exoplayer-hls")
    exclude(group = "androidx.media3", module = "media3-extractor")
}

baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
    mergeIntoMain = true
    baselineProfileOutputDir = "generated/baselineProfiles"
    filter {
        include("com.nuvio.tv.**")
    }
}

sentry {
    includeProguardMapping.set(true)
    autoUploadProguardMapping.set(sentryMappingUploadEnabled)
    uploadNativeSymbols.set(false)
    autoUploadNativeSymbols.set(false)
    includeNativeSources.set(false)
    includeSourceContext.set(false)
    autoUploadSourceContext.set(false)
    includeDependenciesReport.set(false)
    telemetry.set(false)
    sentryAuthToken?.let(authToken::set)
    sentryOrg?.let(org::set)
    sentryProject?.let(projectName::set)
    ignoredBuildTypes.set(setOf("debug"))
    autoInstallation {
        enabled.set(false)
    }
    tracingInstrumentation {
        enabled.set(false)
    }
}

// Same pinned speech runtime as Reshaped tester. Download only during a build, never at
// configuration time, and verify the upstream release before adding it to the classpath.
val sherpaOnnxVersion = "1.13.8"
val sherpaOnnxSha256 = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
val sherpaOnnxAar = layout.buildDirectory.file("audio-sync/sherpa-onnx-$sherpaOnnxVersion.aar")
val downloadAudioSyncRuntime by tasks.registering {
    inputs.property("version", sherpaOnnxVersion)
    inputs.property("sha256", sherpaOnnxSha256)
    outputs.file(sherpaOnnxAar)
    doLast {
        val version = inputs.properties.getValue("version") as String
        val checksum = inputs.properties.getValue("sha256") as String
        val aar = outputs.files.singleFile
        aar.parentFile.mkdirs()
        val partial = File(aar.path + ".part")
        val url = URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-$version.aar")
        try {
            url.toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }.getInputStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(partial.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest == checksum) { "Checksum mismatch for $url" }
            Files.move(partial.toPath(), aar.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            partial.delete()
        }
    }
}

extra["usenetSdkDirectory"] = android.sdkDirectory.absolutePath
extra["usenetNdkVersion"] = android.ndkVersion
apply(from = rootProject.file("native/usenet/android.gradle.kts"))

apply(from = rootProject.file("gradle/mpv-native.gradle"))

dependencies {
    add("mobileImplementation", "com.google.android.gms:play-services-cast-framework:22.3.1")
    add("mobileImplementation", "androidx.media3:media3-transformer:1.8.0")
    implementation(files(sherpaOnnxAar).builtBy(downloadAudioSyncRuntime))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")
    val composeBom = platform("androidx.compose:compose-bom:2026.05.01")

    // Source-retention nullness annotations (MonotonicNonNull / RequiresNonNull /
    // EnsuresNonNull) used by the vendored Matroska extractor in
    // com.nuvio.tv.core.player.dvmkv. Media3 keeps these compileOnly in its own
    // build, so they aren't on our classpath via the prebuilt AARs.
    compileOnly("org.checkerframework:checker-qual:3.43.0")

    baselineProfile(project(":baselineprofile"))
    implementation(libs.androidx.core.ktx)
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.profileinstaller)
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.palette:palette:1.0.0")
    implementation(composeBom)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.tvprovider)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation("androidx.activity:activity-compose:1.11.0")

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    // Networking
    implementation(libs.retrofit)
    implementation(libs.retrofit.moshi)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.moshi)
    ksp(libs.moshi.codegen)

    // Coroutines
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    // Image Loading
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.network.cache.control)

    // Navigation
    implementation(libs.navigation.compose)

    // DataStore
    implementation(libs.datastore.preferences)

    // ViewModel
    implementation(libs.lifecycle.viewmodel.compose)

    // Media3 — remaining stock modules from Maven (not forked)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.smoothstreaming)
    implementation(libs.media3.exoplayer.rtsp)
    implementation(libs.media3.decoder)
    implementation(libs.media3.session)
    implementation(libs.media3.container)
    implementation("androidx.media3:media3-effect:1.8.0")

    // Transitive dependencies required by forked local AARs (not bundled in AARs):
    // - Guava: needed by lib-common (ImmutableList/ImmutableSet in Tracks, Player API)
    // - media3-database: needed by lib-datasource (cache/storage layer)
    // - annotation-experimental: needed by lib-common (OptIn annotations)
    implementation("com.google.guava:guava:33.3.1-android")
    implementation("androidx.media3:media3-database:1.8.0")
    implementation("androidx.annotation:annotation-experimental:1.3.1")

    // Nuvio Engine local AARs (replaces lib-exoplayer, lib-common, lib-datasource, lib-datasource-okhttp, lib-exoplayer-hls, lib-extractor)
    implementation(files(
        "libs/lib-common-release.aar",
        "libs/lib-datasource-release.aar",
        "libs/lib-datasource-okhttp-release.aar",
        "libs/lib-exoplayer-release.aar",
        "libs/lib-exoplayer-hls-release.aar",
        "libs/lib-extractor-release.aar"
    ))
    implementation(libs.media3.ui)

    // Local decoder AARs (AV1, IAMF, MPEG-H)
    implementation(files(
        "libs/lib-decoder-av1-release.aar",
        "libs/lib-decoder-mpegh-release.aar"
    ))
    add("fullImplementation", files("libs/lib-decoder-iamf-release.aar"))
    implementation(files("libs/lib-nuvio-engine-android-0.1.9.aar"))
    if (useLocalFfmpegDecoder) {
        implementation(project(":ffmpeg-decoder-downmix"))
    } else {
        implementation(files("libs/lib-decoder-ffmpeg-release.aar"))
    }

    // libass - atlas-based subtitle rendering (from NuvioMedia/nuvio-libass)
    implementation(files("libs/nuvio-libass-release.aar"))
    // Local nextlib-mediainfo fork (static FFmpeg; no libav*.so in final AAR)
    implementation(files("libs/nextlib-mediainfo-local.aar"))
    implementation("tv.seekr:seekr-core:0.2.0")
    // Runtime dependency of the multi-instance wrapper packaged by mpv-native.gradle.
    implementation("org.jetbrains.kotlinx:atomicfu:0.27.0")
    implementation("dev.chrisbanes.haze:haze-android:1.7.2") {
        exclude(group = "org.jetbrains.compose.ui")
        exclude(group = "org.jetbrains.compose.foundation")
    }

    implementation(libs.gson)

    add("fullImplementation", files("libs/quickjs-kt-android-1.0.5-nuvio.aar"))
    add("fullImplementation", libs.jsoup)
    add("fullImplementation", "com.fasterxml.jackson.core:jackson-databind:2.17.0")
    add("fullImplementation", "com.fasterxml.jackson.module:jackson-module-kotlin:2.17.0")
    add("fullImplementation", libs.okhttp.dnsoverhttps)
    add("fullImplementation", libs.nicehttp)
    // CS3 packages call the 0.2.4 nextElementSibling() ABI directly.
    add("fullImplementation", libs.ksoup)
    add("fullImplementation", libs.conscrypt.android)
    add("fullImplementation", "com.github.MuntashirAkon:libadb-android:3.1.1")
    add("fullImplementation", "org.bouncycastle:bcpkix-jdk15to18:1.81")
    // StreamPlay and other recent CS3 packages call runBlockingK. 1.11 also retains the older ABI.
    add("fullImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Downloaded CloudStream settings fragments use Material Views (including bottom sheets).
    add("fullImplementation", "com.google.android.material:material:1.12.0")
    add("fullImplementation", "com.github.recloudstream.cloudstream:library:${libs.versions.cloudstream.get()}") {
        exclude(group = "org.mozilla", module = "rhino")
        exclude(group = "com.github.AmarullisVFX", module = "newpipeextractor")
        exclude(group = "com.github.AmaryllisVFX", module = "newpipeextractor")
        exclude(group = "com.github.AmaryllisVFX.newpipeextractor")
        exclude(group = "info.debatty", module = "java-string-similarity")
    }

    // Markdown rendering
    implementation(libs.markdown.renderer.m3)

    add("fullImplementation", libs.crypto.js)
    // QR code + local server for addon management
    implementation(libs.nanohttpd)
    implementation("com.google.re2j:re2j:1.8")
    // Decode bounded 7z metadata. Video payloads stay on the seekable NNTP path.
    implementation("org.tukaani:xz:1.10")
    implementation(libs.zxing.core)


    // Supabase
    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.storage)
    implementation(libs.supabase.realtime)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.sentry.android)

    // Kotlinx Serialization
    implementation(libs.kotlinx.serialization.json)

    // Performance profiling
    implementation("androidx.metrics:metrics-performance:1.0.0-rc01")  // JankStats
    debugImplementation("androidx.compose.runtime:runtime-tracing")

    add("fullImplementation", "org.webjars.npm:crypto-js:4.2.0")

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.json:json:20250517")
    // Use the same provider as libadb's certificate builder. Robolectric's older
    // bcprov contains duplicate classes that fail at runtime with bcpkix 1.81.
    testImplementation("org.robolectric:robolectric:4.14.1") {
        exclude(group = "org.bouncycastle", module = "bcprov-jdk18on")
    }
    testImplementation("org.bouncycastle:bcprov-jdk15to18:1.81")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("io.mockk:mockk:1.13.12")
    testImplementation("com.squareup.okhttp3:mockwebserver:5.3.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
