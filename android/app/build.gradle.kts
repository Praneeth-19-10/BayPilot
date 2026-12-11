import java.net.URI

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

fun validateReleaseEndpoints(rawBaseUrl: String?, rawWsUrl: String?): String? {
  fun validateSingleUrl(raw: String?, requiredScheme: String, label: String, requirePath: Boolean, requireTrailingSlash: Boolean): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isBlank()) {
      return "$label is missing or blank."
    }
    if (trimmed.any { it.isWhitespace() || it == '"' || it == '\\' }) {
      return "$label contains invalid whitespace or escape characters."
    }
    val uri = try {
      URI(trimmed)
    } catch (e: Exception) {
      return "$label is not a valid URI: ${e.message}"
    }
    if (!uri.scheme.equals(requiredScheme, ignoreCase = false)) {
      return "$label must use the '$requiredScheme://' scheme (got '${uri.scheme ?: "none"}')."
    }
    if (!uri.userInfo.isNullOrBlank() || (uri.rawAuthority?.contains('@') == true)) {
      return "$label must not embed credentials or userinfo in the URL."
    }
    val host = uri.host?.lowercase()?.trim('.').orEmpty()
    if (host.isBlank() || !host.contains('.')) {
      return "$label must specify a valid public hostname (got '${uri.host ?: ""}')."
    }
    val blockedExactHosts = setOf(
      "localhost", "127.0.0.1", "0.0.0.0", "::1", "10.0.2.2",
      "parksmart.mobility", "api.parksmart.mobility",
      "example.com", "example.org", "example.net"
    )
    val blockedSuffixes = listOf(
      ".local", ".localhost", ".internal", ".example", ".test", ".invalid",
      ".parksmart.mobility", ".example.com", ".example.org", ".example.net"
    )
    val hostTokens = host.split('.', '-', '_').filter { it.isNotBlank() }.toSet()
    val blockedMarkers = setOf("placeholder", "yourdomain", "changeme", "dummy", "fake")
    if (
      host in blockedExactHosts ||
      blockedSuffixes.any { host.endsWith(it) } ||
      hostTokens.any { it in blockedMarkers }
    ) {
      return "$label cannot use placeholder, loopback, emulator, or local hostname '$host'."
    }
    if (requireTrailingSlash && !trimmed.endsWith("/")) {
      return "$label must end with '/' for Retrofit baseUrl compatibility."
    }
    if (requirePath && (uri.path.isNullOrBlank() || uri.path == "/")) {
      return "$label must include the WebSocket endpoint path (e.g. '/ws/parking')."
    }
    return null
  }

  val baseErr = validateSingleUrl(
    raw = rawBaseUrl,
    requiredScheme = "https",
    label = "BAYPILOT_RELEASE_BASE_URL",
    requirePath = false,
    requireTrailingSlash = true
  )
  if (baseErr != null) return baseErr

  val wsErr = validateSingleUrl(
    raw = rawWsUrl,
    requiredScheme = "wss",
    label = "BAYPILOT_RELEASE_WS_URL",
    requirePath = true,
    requireTrailingSlash = false
  )
  if (wsErr != null) return wsErr

  return null
}

val releaseBaseUrlProp = providers.gradleProperty("BAYPILOT_RELEASE_BASE_URL")
  .orElse(providers.environmentVariable("BAYPILOT_RELEASE_BASE_URL"))
  .orNull
  ?.trim()
  .orEmpty()

val releaseWsUrlProp = providers.gradleProperty("BAYPILOT_RELEASE_WS_URL")
  .orElse(providers.environmentVariable("BAYPILOT_RELEASE_WS_URL"))
  .orNull
  ?.trim()
  .orEmpty()

val releaseEndpointValidationError: String? = validateReleaseEndpoints(releaseBaseUrlProp, releaseWsUrlProp)
val effectiveReleaseBaseUrl = if (releaseEndpointValidationError == null) releaseBaseUrlProp else ""
val effectiveReleaseWsUrl = if (releaseEndpointValidationError == null) releaseWsUrlProp else ""

val debugProfileProp = providers.gradleProperty("BAYPILOT_DEBUG_PROFILE")
  .orElse(providers.environmentVariable("BAYPILOT_DEBUG_PROFILE"))
  .orNull
  ?.trim()
  ?.lowercase()
  ?.ifBlank { null }

val explicitDebugBaseUrl = providers.gradleProperty("BAYPILOT_DEBUG_BASE_URL")
  .orElse(providers.environmentVariable("BAYPILOT_DEBUG_BASE_URL"))
  .orNull
  ?.trim()
  ?.ifBlank { null }

val explicitDebugWsUrl = providers.gradleProperty("BAYPILOT_DEBUG_WS_URL")
  .orElse(providers.environmentVariable("BAYPILOT_DEBUG_WS_URL"))
  .orNull
  ?.trim()
  ?.ifBlank { null }

val resolvedDebugProfile = when {
  explicitDebugBaseUrl != null || explicitDebugWsUrl != null -> "custom"
  debugProfileProp == "usb" -> "usb"
  else -> "emulator"
}

val rawDebugBaseUrl = explicitDebugBaseUrl ?: when (resolvedDebugProfile) {
  "usb" -> "http://127.0.0.1:8000/"
  else -> "http://10.0.2.2:8000/"
}

val debugBaseUrlProp = if (rawDebugBaseUrl.endsWith("/")) rawDebugBaseUrl else "$rawDebugBaseUrl/"

val debugWsUrlProp = explicitDebugWsUrl ?: when (resolvedDebugProfile) {
  "usb" -> "ws://127.0.0.1:8000/ws/parking"
  else -> "ws://10.0.2.2:8000/ws/parking"
}

android {
  namespace = "com.parksmart.app"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.parksmart.app"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      buildConfigField("String", "BASE_URL", "\"$effectiveReleaseBaseUrl\"")
      buildConfigField("String", "WS_URL", "\"$effectiveReleaseWsUrl\"")
      buildConfigField("String", "DEBUG_ENDPOINT_PROFILE", "\"release\"")
    }
    debug {
      buildConfigField("String", "BASE_URL", "\"$debugBaseUrlProp\"")
      buildConfigField("String", "WS_URL", "\"$debugWsUrlProp\"")
      buildConfigField("String", "DEBUG_ENDPOINT_PROFILE", "\"$resolvedDebugProfile\"")
    }
    create("candidate") {
      initWith(getByName("debug"))
      matchingFallbacks += listOf("debug")
      isDebuggable = true
      buildConfigField("String", "BASE_URL", "\"$debugBaseUrlProp\"")
      buildConfigField("String", "WS_URL", "\"$debugWsUrlProp\"")
      buildConfigField("String", "DEBUG_ENDPOINT_PROFILE", "\"$resolvedDebugProfile\"")
    }
  }
  sourceSets {
    getByName("candidate") {
      res.srcDir("src/debug/res")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    buildConfig = true
    aidl = false
    shaders = false
  }

  testOptions {
    unitTests.isReturnDefaultValues = true
    unitTests.isIncludeAndroidResources = true
    unitTests.all {
      // Avoid Oracle HotSpot JDK 17.0.11 C2 JIT crash (jvm.dll+0x65a000) under Windows unit test runs
      it.jvmArgs("-Xmx1024m", "-XX:TieredStopAtLevel=1")
    }
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(composeBom)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation("androidx.work:work-testing:2.9.0")
  testImplementation(libs.androidx.test.core)
  testImplementation(libs.androidx.test.ext.junit)
  testImplementation("org.robolectric:robolectric:4.14.1")

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  // Networking: Retrofit & OkHttp
  implementation("com.squareup.retrofit2:retrofit:2.11.0")
  implementation("com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0")
  implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
  implementation("com.squareup.okhttp3:okhttp:4.12.0")
  implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

  // WorkManager
  implementation("androidx.work:work-runtime-ktx:2.9.0")

  // Secure Credential & Token Storage
  implementation("androidx.security:security-crypto:1.1.0-alpha06")
}

abstract class VerifyReleaseEndpointConfigTask : org.gradle.api.DefaultTask() {
  @get:org.gradle.api.tasks.Input
  @get:org.gradle.api.tasks.Optional
  abstract val validationError: org.gradle.api.provider.Property<String>

  @get:org.gradle.api.tasks.Input
  abstract val baseUrl: org.gradle.api.provider.Property<String>

  @get:org.gradle.api.tasks.Input
  abstract val wsUrl: org.gradle.api.provider.Property<String>

  @org.gradle.api.tasks.TaskAction
  fun verify() {
    val err = validationError.orNull
    if (!err.isNullOrBlank()) {
      throw GradleException(
        "Release build blocked: $err " +
          "Supply valid deployment URLs via Gradle properties or environment variables, e.g. " +
          "-PBAYPILOT_RELEASE_BASE_URL=https://<deployed-host>/ -PBAYPILOT_RELEASE_WS_URL=wss://<deployed-host>/ws/parking"
      )
    }
    println("Verified release endpoints: BASE_URL=${baseUrl.get()} WS_URL=${wsUrl.get()}")
  }
}

val verifyReleaseEndpointConfig = tasks.register<VerifyReleaseEndpointConfigTask>("verifyReleaseEndpointConfig") {
  group = "verification"
  description = "Fails release builds unless valid non-placeholder HTTPS and WSS endpoints are provided via BAYPILOT_RELEASE_BASE_URL and BAYPILOT_RELEASE_WS_URL."
  validationError.set(releaseEndpointValidationError)
  baseUrl.set(effectiveReleaseBaseUrl)
  wsUrl.set(effectiveReleaseWsUrl)
}

tasks.configureEach {
  if (name != "verifyReleaseEndpointConfig" &&
    (name.contains("Release") || name == "bundleRelease" || name == "assembleRelease")
  ) {
    dependsOn(verifyReleaseEndpointConfig)
  }
}
