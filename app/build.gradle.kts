import com.android.build.api.variant.BuildConfigField
import com.android.build.api.variant.HasHostTestsBuilder
import com.android.build.api.variant.HostTestBuilder
import dev.detekt.gradle.Detekt
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.process.ExecOperations
import java.net.URLEncoder
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.ksp)
    alias(libs.plugins.detekt)
}

fun clientIdIn(file: File?): String? = file?.takeIf { it.isFile }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    ?.getProperty("twitch.clientId")?.takeIf { it.isNotBlank() }

/**
 * The local.properties of the main checkout, when this is a `git worktree` of it. The file is not
 * committed, so a new worktree has none of its own.
 */
fun mainCheckoutLocalProperties(): File? {
    // In a worktree, .git is a file pointing at .git/worktrees/<name> of the main checkout, and
    // the commondir there leads back to that .git.
    val dotGit = rootProject.file(".git").takeIf { it.isFile } ?: return null
    val gitDir = rootProject.file(dotGit.readText().trim().removePrefix("gitdir:").trim())
    val commonDir = gitDir.resolve("commondir").takeIf { it.isFile }?.readText()?.trim() ?: return null
    return gitDir.resolve(commonDir).canonicalFile.parentFile.resolve("local.properties")
}

/** An environment variable; empty counts as unset, since CI sets empty ones. */
fun env(name: String): String? = providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }

// The Twitch Client ID is in local.properties (not committed): twitch.clientId=... CI has no
// local.properties and passes the ID from a secret.
val twitchClientId: String = clientIdIn(rootProject.file("local.properties"))
    ?: clientIdIn(mainCheckoutLocalProperties())
    ?: env("TWITCH_CLIENT_ID").orEmpty()

// Without the ID the app still joins chats, but Twitch's API refuses it every request, so Twitch
// emotes and badges stay away and the chat says Twitch cannot be reached. That is enough for many
// changes, so a contributor can start without registering an app at Twitch; the release workflow
// stops without the ID on its own.
if (twitchClientId.isEmpty()) {
    logger.warn(
        "w: No Twitch Client ID, so this build reads chat as a guest only, without login, Twitch emotes and badges. " +
            "For those, put twitch.clientId=... into local.properties or set TWITCH_CLIENT_ID.",
    )
}

/**
 * `-Punsigned`: the release and nightly workflows build without a key and sign in a job of their
 * own, so no Gradle plugin or library ever sees it. Without it a release build is signed with the
 * debug key, which keeps it installable for testing.
 */
val unsigned = project.hasProperty("unsigned")

// Written by "./gradlew releaseVersion" from the entries in pending-changelog/; never edited by
// hand.
val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

/**
 * Whether the app offers to support Chatter. Off until GitHub Sponsors is set up: nothing to link
 * to or claim. The supporter badge does not depend on it; it comes from Chatter's API, so a new
 * supporter goes into the API's database, not into a release.
 */
val sponsoring = false

/**
 * Whether this is the APK installed from GitHub releases rather than the Play build. The release
 * workflow passes `-Pdistribution=github`; forgetting it can only leave out what Play must not see.
 */
val sideloaded = (project.findProperty("distribution") as String?) == "github"

/** `-Pdistribution=play` makes a debug build look for updates on Play, which a release does anyway. */
val asOnPlay = (project.findProperty("distribution") as String?) == "play"

/**
 * Whether this build may link to GitHub Sponsors. Play requires in-app payments to use its billing,
 * so only the sideloaded APK carries the link. Forgetting `-Pdistribution=github` can only leave
 * the link out.
 */
val sponsorLink = sponsoring && sideloaded

/**
 * The short hash of the commit a nightly build is made from, `-Pnightly=<hash>`; null for every
 * other build. Nightly is a release build under its own application id, so it installs next to
 * Chatter. The nightly workflow builds it.
 */
val nightlyCommit: String? = (project.findProperty("nightly") as String?)?.takeIf { it.isNotBlank() }
val nightly = nightlyCommit != null

/**
 * The number of commits on master, `-PnightlyVersionCode=<n>`. Android refuses an update to a lower
 * versionCode, and this one only grows, so every nightly installs over the one before.
 */
val nightlyVersionCode: Int? = if (nightly) {
    (project.findProperty("nightlyVersionCode") as String?)?.toIntOrNull()
        ?: throw GradleException("-Pnightly needs -PnightlyVersionCode, the number of commits on master.")
} else {
    null
}

/**
 * Whether assistants may be let into Chatter (Settings → Beta features). Off while Gemini only calls
 * the AppFunctions of apps in Google's preview; the functions in `assistant/` are built and waiting,
 * and are tested with `adb shell cmd app_function`. Turning it on also brings back the assistant
 * sections of the privacy policy and data safety notes, as commit 81a8da3 had them.
 */
val assistantAccess = false

/**
 * The two build types the baselineprofile plugin adds: the one the profile is recorded on and the
 * one the macrobenchmark measures. A separate app, since the connected test wipes it and uninstalls
 * it afterwards, and the only builds that can be told to read a channel as a guest (see
 * MainActivity), which gets the journeys past the login.
 */
val profilingBuildTypes = listOf("nonMinifiedRelease", "benchmarkRelease")

android {
    namespace = "me.lesh.chatter"
    // Compose 1.13 refuses to build against less than 37.1.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "me.lesh.chatter"
        minSdk = 33
        // Moving to 37 brings Android 17's behaviour changes, which want trying on a phone rather
        // than following a warning; it gets a change of its own.
        //noinspection OldTargetApi
        targetSdk = 36
        versionCode = nightlyVersionCode ?: versionProps.getProperty("versionCode").toInt()
        // A nightly names the last release and its commit: "0.9.0-nightly+6d134cb".
        versionName = versionProps.getProperty("version") + (nightlyCommit?.let { "-nightly+$it" } ?: "")
        buildConfigField("String", "TWITCH_CLIENT_ID", "\"$twitchClientId\"")
        buildConfigField("boolean", "ASSISTANT_ACCESS", "$assistantAccess")
        buildConfigField("boolean", "NIGHTLY", "$nightly")
        // Release, Nightly and the debug build can sit side by side, so the launcher tells them apart.
        resValue("string", "app_name", if (nightly) "Chatter Nightly" else "Chatter")
        // Which launcher alias the manifest enables; AppIcon.default must agree.
        manifestPlaceholders["lightIconEnabled"] = "${!nightly}"
        manifestPlaceholders["nightlyIconEnabled"] = "$nightly"
        manifestPlaceholders["devBuildIconEnabled"] = "false"
        // True in debug builds, which offer the Dev build app icon.
        buildConfigField("boolean", "DEV_BUILD", "false")
        // True only in profilingBuildTypes.
        buildConfigField("boolean", "PROFILING", "false")

        // The androidTest microbenchmark (see testBuildType). Emulators are allowed, but
        // their numbers can only be compared with each other.
        testInstrumentationRunner = "androidx.benchmark.junit4.AndroidBenchmarkRunner"
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"

        // No device with 32-bit x86 runs Android 13; even the emulator images are 64-bit only.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        debug {
            // An app of its own, so it installs next to the signed release instead of over it.
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "Chatter Dev")
            manifestPlaceholders["lightIconEnabled"] = "false"
            manifestPlaceholders["devBuildIconEnabled"] = "true"
            // People building the app themselves get the link.
            buildConfigField("boolean", "SPONSOR_LINK", "$sponsoring")
            buildConfigField("boolean", "UPDATE_CHECK", "${!asOnPlay}")
            buildConfigField("boolean", "PLAY_UPDATES", "$asOnPlay")
            buildConfigField("boolean", "DEV_BUILD", "true")
        }
        release {
            buildConfigField("boolean", "SPONSOR_LINK", "$sponsorLink")
            // Play forbids pointing elsewhere for updates, so only the sideloaded APK checks GitHub
            // and the Play build asks Play. Not a nightly: the latest release is the other app.
            buildConfigField("boolean", "UPDATE_CHECK", "${sideloaded && !nightly}")
            buildConfigField("boolean", "PLAY_UPDATES", "${!sideloaded && !nightly}")
            if (nightly) applicationIdSuffix = ".nightly"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (unsigned) null else signingConfigs.getByName("debug")
        }
        // What the microbenchmark runs against: the debug build, not debuggable, since debuggable
        // apps run without optimizations. Not minified, so the benchmark can reach the classes R8
        // would rename or remove.
        create("microbenchmark") {
            initWith(getByName("debug"))
            isDebuggable = false
            // A separate app: the connected test uninstalls it afterwards, which must not hit the
            // user's own Chatter.
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    testBuildType = "microbenchmark"
    // AOT-compiles the app when a connected test installs it, like the benchmark plugin does;
    // interpreted code would measure the JIT.
    experimentalProperties["android.experimental.force-aot-compilation"] = true

    // Chatter is in English and German. Without the filter the libraries bring their strings in
    // some 80 languages, the biggest part of the APK after the code.
    androidResources {
        localeFilters += listOf("en", "de")
    }

    packaging {
        resources {
            // Metadata for Kotlin reflection and the coroutines debugger, neither of which the app uses.
            excludes += listOf("kotlin/**", "DebugProbesKt.bin")
            // Library versions for Android Studio's inspectors; no code reads them.
            excludes += "META-INF/*.version"
            // Copies of the Apache 2.0 license, which Settings -> About shows. Listed one by one: the
            // LICENSE.txt of datastore-preferences-external-protobuf is protobuf's own and has to ship.
            excludes += listOf(
                "META-INF/androidx/annotation/**/LICENSE.txt",
                "META-INF/androidx/collection/**/LICENSE.txt",
                "META-INF/androidx/lifecycle/**/LICENSE.txt",
                "META-INF/androidx/datastore/datastore-core-okio/LICENSE.txt",
                "META-INF/androidx/datastore/datastore-preferences-proto/LICENSE.txt",
            )
            // Maven versions of Google's libraries. ML Kit looks up its own, so genai-*.properties and
            // common.properties stay.
            excludes += listOf("play-services-*.properties", "firebase-*.properties", "transport-*.properties")
            excludes += listOf("app-update.properties", "core-common.properties")
        }
        jniLibs {
            // Only DataStore's MultiProcessDataStoreFactory loads it, and Chatter runs in one process.
            excludes += "**/libdatastore_shared_counter.so"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    lint {
        // Keeps the warning count at zero. Warnings that do not apply are suppressed at the spot,
        // with the reason.
        warningsAsErrors = true
        // Dependabot offers new versions (.github/dependabot.yml). As lint warnings they would fail
        // every build the day a release comes out.
        disable += setOf("NewerVersionAvailable", "GradleDependency", "AndroidGradlePluginVersion")
        // The cut-down lint every release build would run; CI runs the full lintRelease and a
        // release only builds a commit CI passed, so it would only analyse the same code twice.
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests {
            // The repositories log when a provider does not answer, which the tests exercise.
            // android.util.Log throws in plain JVM tests unless stubbed.
            isReturnDefaultValues = true
            all {
                // With -q Gradle only counts the failures, and the report behind its link has to be
                // opened to learn which test it was and why.
                it.testLogging.quiet {
                    events("failed")
                    exceptionFormat = TestExceptionFormat.FULL
                }
            }
        }
        // Renders the previews in src/screenshotTest on the computer, no phone needed;
        // docs/screenshot-tests.md has the commands.
        screenshotTests.create("screenshotTest") {
            engineVersion = libs.versions.screenshot.get()
            targetVariants.add("debug")
            dependencies {
                implementation(libs.compose.ui.tooling)
                implementation(libs.screenshot.validation.api)
            }
        }
    }
}

/**
 * The changelog under Settings -> About is the repository's CHANGELOG.md, shipped as the asset
 * changelog.md, so there is no second copy.
 */
abstract class CopyChangelog : DefaultTask() {
    @get:InputFile
    abstract val changelog: RegularFileProperty

    /** Set by the Android variant API, which also makes the build depend on this task. */
    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun run() {
        changelog.get().asFile.copyTo(assets.get().asFile.resolve("changelog.md"), overwrite = true)
    }
}

val copyChangelog = tasks.register<CopyChangelog>("copyChangelog") {
    description = "Ships the repo's CHANGELOG.md as an app asset."
    changelog.set(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
}

/**
 * Logs the debug build on the connected phone or emulator in, for emulators Twitch's login page
 * turns away. Without `-Ptoken` it prints the address to get one in a desktop browser; with it, it
 * leaves the token where the app's DevLogin reads it on start, and restarts the app.
 */
abstract class DevLoginTask : DefaultTask() {
    @get:Inject
    abstract val exec: ExecOperations

    @get:Internal
    abstract val adb: RegularFileProperty

    @get:Internal
    abstract val appId: Property<String>

    @get:Internal
    abstract val authorizeUrl: Property<String>

    /** The token, or the whole `http://localhost/#access_token=...` address it came back in. */
    @get:Internal
    abstract val token: Property<String>

    /** Which device, by the serial `adb devices` lists; only needed when more than one is connected. */
    @get:Internal
    abstract val device: Property<String>

    @TaskAction
    fun run() {
        val given = token.orNull?.trim()
        if (given.isNullOrEmpty()) {
            logger.lifecycle(
                """
                |Open this in a desktop browser and log in:
                |
                |${authorizeUrl.get()}
                |
                |Twitch then sends the browser to http://localhost/#access_token=..., which does not load.
                |Copy that address from the address bar and run:
                |
                |./gradlew devLogin -Ptoken="<the address>"
                |
                |With more than one device connected, add -Pdevice=<serial from adb devices>.
                """.trimMargin(),
            )
            return
        }
        val accessToken = Regex("access_token=([^&]+)").find(given)?.groupValues?.get(1) ?: given
        // Also keeps the shell command below free of anything the device shell would interpret.
        require(accessToken.matches(Regex("[a-z0-9]{20,}"))) { "That does not look like a Twitch token." }
        val app = appId.get()
        adb("shell", "run-as $app sh -c 'mkdir -p files && echo $accessToken > files/dev-login-token'")
        adb("shell", "am force-stop $app")
        adb("shell", "am start -n $app/me.lesh.chatter.MainActivity")
        logger.lifecycle("Token handed over, Chatter restarted. adb logcat -s DevLogin says how it went.")
    }

    private fun adb(vararg args: String) {
        val target = device.orNull?.let { listOf("-s", it) }.orEmpty()
        exec.exec { commandLine(listOf(adb.get().asFile.absolutePath) + target + args) }
    }
}

tasks.register<DevLoginTask>("devLogin") {
    description = "Logs the installed debug build in with a token, for emulators Twitch's login turns away."
    adb.set(androidComponents.sdkComponents.adb)
    appId.set(android.defaultConfig.applicationId + android.buildTypes.getByName("debug").applicationIdSuffix.orEmpty())
    token.set(providers.gradleProperty("token"))
    device.set(providers.gradleProperty("device"))
    // TwitchScopes.kt is the one list of scopes; read here so the token can do what the app does.
    val scopes = Regex("\"([a-z]+(?::[a-z_]+)+)\"")
        .findAll(file("src/main/java/me/lesh/chatter/auth/TwitchScopes.kt").readText())
        .map { it.groupValues[1] }
        .joinToString(" ")
    fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)
    authorizeUrl.set(
        "https://id.twitch.tv/oauth2/authorize?response_type=token&client_id=${encode(twitchClientId)}" +
            "&redirect_uri=${encode("http://localhost")}&scope=${encode(scopes)}&force_verify=true",
    )
}

androidComponents {
    // Unit tests only come with the testBuildType, which is the microbenchmark now; they belong to
    // the debug build, and CI runs testDebugUnitTest.
    beforeVariants(selector().withBuildType("debug")) { variant ->
        (variant as HasHostTestsBuilder).hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
    beforeVariants(selector().withBuildType("microbenchmark")) { variant ->
        (variant as HasHostTestsBuilder).hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
    }
    for (buildType in profilingBuildTypes) {
        onVariants(selector().withBuildType(buildType)) { variant ->
            variant.applicationId.set("me.lesh.chatter.profiling")
            variant.buildConfigFields?.put("PROFILING", BuildConfigField("boolean", "true", null))
        }
    }
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyChangelog, CopyChangelog::assets)
        // The real DevLogin is in src/debug. Every other build, a new build type included, gets
        // the empty one, so a token from outside can never log in a build that is handed out.
        if (variant.buildType != "debug") variant.sources.kotlin?.addStaticSourceDirectory("src/withoutDevLogin/java")
    }
}

// Only the debug build and its unit tests, with types resolved: many of the rules need them, and CI
// compiles both for the tests anyway. "detekt" and "detektBaseline" alone would do without types.
detekt {
    source.setFrom()
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
    parallel = true
    baseline = rootProject.file("config/detekt/baseline.xml")
}
tasks.named("detekt") { dependsOn("detektDebug", "detektDebugUnitTest") }
// What CI checks on a pull request: with -PchangedFiles=<list>, detekt only sees the files the list
// names, one path per line from the root. The rest comes from the compiled classes, so types still
// resolve. lint-changed.gradle.kts does the same for lint.
//
// The files are copied by a task because the list may only be read while tasks run: read any
// earlier, even in an include, it would void the configuration cache for every pull request.
providers.gradleProperty("changedFiles").orNull?.let { path ->
    val list = rootProject.file(path)
    val root = rootDir
    val copies = rootProject.file(".gradle/detekt-changed")
    val copyChangedFiles = tasks.register("copyChangedFiles") {
        doLast {
            copies.deleteRecursively()
            list.readLines().filter { it.endsWith(".kt") && root.resolve(it).isFile }
                .forEach { root.resolve(it).copyTo(copies.resolve(it)) }
        }
    }
    val appClasses = layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")
    // The detekt tasks exist only once the variants do.
    afterEvaluate {
        for ((name, sourceSets) in mapOf("detektDebug" to listOf("main", "debug"), "detektDebugUnitTest" to listOf("test", "testDebug"))) {
            tasks.named<Detekt>(name) {
                dependsOn(copyChangedFiles, "compileDebugKotlin")
                setSource(fileTree(copies) { sourceSets.forEach { include("app/src/$it/**") } })
                libraries.from(appClasses)
            }
        }
    }
    // The AppFunctions compiler reads every file to find the few that use them. As long as none of
    // those changed, what it generated for master is still right. Only on CI: elsewhere the last
    // build may have been of another branch.
    val generated = layout.buildDirectory.dir("generated/ksp")
    if (providers.environmentVariable("CI").isPresent) tasks.matching { it.name.startsWith("ksp") && it.name.endsWith("Kotlin") }.configureEach {
        onlyIf("a file with AppFunctions changed") {
            !generated.get().asFile.exists() || list.readLines().any { changed -> "/assistant/" in changed || root.resolve(changed).let { it.extension == "kt" && it.isFile && "androidx.appfunctions" in it.readText() } }
        }
    }
    extra["androidSdk"] = androidComponents.sdkComponents.sdkDirectory
    apply(from = "lint-changed.gradle.kts")
}
tasks.named("detektBaseline") { dependsOn("detektBaselineDebug", "detektBaselineDebugUnitTest") }

ksp {
    // Collects the app's functions into the one index Android reads; without it none are found.
    arg("appfunctions:aggregateAppFunctions", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigationevent.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.browser)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.okhttp)
    // Linear-time regular expressions for the user's rules; see RuleEngine.
    implementation(libs.re2j)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    // Gemini Nano on the phone, for the catch-up summary; see OnDeviceModel.
    implementation(libs.mlkit.genai.prompt)
    // Whether Google Play has an update; see PlayStore.
    implementation(libs.play.app.update)
    // The token login's QR scanner; see ui/QrScanner.kt.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    // What Gemini and other assistants may do in Chatter; see assistant/ChatterFunctions.
    implementation(libs.androidx.appfunctions)
    ksp(libs.androidx.appfunctions.compiler)

    testImplementation(libs.junit)
    // Lets tests control coroutines and dispatcher clocks.
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.benchmark.junit4)
    // The benchmark runs in the measured app's process and needs an activity and a permission
    // there; only that build gets them. See testBuildType.
    "microbenchmarkImplementation"(libs.androidx.benchmark.junit4)
    // The test APK runs against the app's copy of the test runner; the one benchmark-junit4 brings is
    // too old for ActivityScenario in the flow tests.
    "microbenchmarkImplementation"(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // Taps through the real screens in ScreenRestoreTest.
    androidTestImplementation(libs.androidx.test.uiautomator)

    // The profile from :baselineprofile, compiled into the release APK.
    baselineProfile(project(":baselineprofile"))
}
