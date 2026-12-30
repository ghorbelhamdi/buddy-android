plugins {
    id("com.android.application")
}

// Version lives in BuildInfo.java so the Gradle and on-device (build.sh) builds always agree.
val buildInfo = file("src/main/java/app/buddy/assistant/BuildInfo.java").readText()
val appVersionName = Regex("""VERSION = "([^"]+)"""").find(buildInfo)!!.groupValues[1]
val appVersionCode = Regex("""VERSION_CODE = (\d+)""").find(buildInfo)!!.groupValues[1].toInt()

// This module builds the full Buddy (github, fdroid) and Buddy Code (play); Buddy MCP is the mcp-app module. What
// goes into each comes from tools/editions.list, read in the root build.gradle.kts.
@Suppress("UNCHECKED_CAST")
val editionId = rootProject.extra["editionId"] as (String) -> String
@Suppress("UNCHECKED_CAST")
val editionMinSdk = rootProject.extra["editionMinSdk"] as (String) -> Int
@Suppress("UNCHECKED_CAST")
val editionPaths = rootProject.extra["editionPaths"] as (String, String) -> List<String>
@Suppress("UNCHECKED_CAST")
val editionPicks = rootProject.extra["editionPicks"] as (String) -> List<Pair<String, List<String>>>
val apps = listOf("github", "fdroid", "play")
for (app in apps) {
    if (editionPicks(app).isNotEmpty()) {
        throw GradleException("tools/editions.list: assets-pick for $app isn't built here")
    }
}

// A path the list gives all three apps goes into the main source set, and the others into their flavour's. Gradle
// layers a flavour's resources over main's, so play's res-overlay replaces main's strings the way aapt2's -R does on
// the phone. Each source set gets exactly the list's folders: a folder the list doesn't name stays out of both builds.
fun shared(kind: String) = editionPaths(kind, apps[0]).filter { path -> apps.all { path in editionPaths(kind, it) } }
fun own(kind: String, app: String) = editionPaths(kind, app).filter { it !in shared(kind) }
// sets a source folder set to exactly these repository paths
fun com.android.build.api.dsl.AndroidSourceDirectorySet.only(paths: List<String>) {
    directories.clear()
    directories.addAll(paths.map { rootProject.file(it).path })
}
// the engine folder (tools/engine_for_gradle.sh) holds a jniLibs and an assets folder
fun engine(paths: List<String>, sub: String) = paths.map { "$it/$sub" }

// Buddy Code runs no downloaded native models while play's Edition.DOWNLOADED_NATIVE is false (a missing field counts
// as false, as in tools/guard.py), so the libraries only those models use stay out of it. The Hexagon module, built
// for the phone's DSP rather than its CPU, never goes to Play.
val playDownloadsNative = file("src/play/java/app/buddy/assistant/Edition.java").let {
    it.isFile && Regex("""\bDOWNLOADED_NATIVE\s*=\s*true\b""").containsMatchIn(it.readText())
}
val playLeavesOut = listOf("libbuddy_q8_skel.so") +
    (if (playDownloadsNative) emptyList() else listOf("libbuddystt.so", "libbuddyopencl.so"))

android {
    // proot for the built-in Linux ships as native libraries and must be extracted to disk to run
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    namespace = "app.buddy.assistant"
    compileSdk = 36

    defaultConfig {
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    // Release signing comes from environment variables (set as GitHub Actions secrets).
    // Without them, assembleRelease produces an unsigned APK.
    val keystorePath = System.getenv("BUDDY_KEYSTORE")
    val uploadKeystorePath = System.getenv("BUDDY_UPLOAD_KEYSTORE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("BUDDY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BUDDY_KEY_ALIAS") ?: "buddy"
                keyPassword = System.getenv("BUDDY_KEY_PASSWORD") ?: System.getenv("BUDDY_KEYSTORE_PASSWORD")
            }
        }
        // Buddy Code's upload key for Google Play, which signs the app again with its own key
        if (uploadKeystorePath != null) {
            create("upload") {
                storeFile = file(uploadKeystorePath)
                storePassword = System.getenv("BUDDY_UPLOAD_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BUDDY_UPLOAD_KEY_ALIAS") ?: "upload"
                keyPassword = System.getenv("BUDDY_UPLOAD_KEY_PASSWORD")
                    ?: System.getenv("BUDDY_UPLOAD_KEYSTORE_PASSWORD")
            }
        }
    }

    // github: the release on GitHub, which updates itself from GitHub releases.
    // fdroid: built and signed by F-Droid from this source; the same app without the self-updater (F-Droid updates it).
    // play: Buddy Code, the Google Play app, uploaded to Play by hand as an AAB.
    // Each flavour signs its own release, because a signingConfig on the release build type would win over the
    // flavour's, and Buddy Code may need the upload key. Debug builds keep the debug key. findByName rather than
    // getByName: F-Droid's build deletes the signingConfigs block (and lines that only set a signingConfig), and the
    // flavours must then find no key, so its APK stays unsigned.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            applicationId = editionId("github")
            minSdk = editionMinSdk("github")
            signingConfig = signingConfigs.findByName("release")
        }
        create("fdroid") {
            dimension = "store"
            applicationId = editionId("fdroid")
            minSdk = editionMinSdk("fdroid")
            signingConfig = signingConfigs.findByName("release")
        }
        create("play") {
            dimension = "store"
            applicationId = editionId("play")
            minSdk = editionMinSdk("play")
            // the release key until the upload key's secrets exist
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.findByName("release")
        }
    }

    sourceSets {
        getByName("main") {
            java.only(shared("java"))
            kotlin.only(shared("java"))
            res.only(shared("res"))
            assets.only(shared("assets") + engine(shared("engine"), "assets"))
            jniLibs.only(shared("jnilibs") + engine(shared("engine"), "jniLibs"))
            val base = shared("manifest")
            if (base.size != 1 || apps.any { editionPaths("manifest", it) != base }) {
                throw GradleException("tools/editions.list: github, fdroid and play need the one same base manifest")
            }
            manifest.srcFile(rootProject.file(base[0]))
        }
        for (app in apps) {
            getByName(app) {
                java.only(own("java", app))
                kotlin.only(own("java", app))
                res.only(own("res", app) + editionPaths("res-overlay", app))
                assets.only(own("assets", app) + engine(own("engine", app), "assets"))
                jniLibs.only(own("jnilibs", app) + engine(own("engine", app), "jniLibs"))
                // Gradle merges a flavour's manifest into main's, and a source set holds one manifest
                val adds = editionPaths("manifest-add", app)
                if (adds.size > 1) throw GradleException("tools/editions.list: more than one manifest-add for $app")
                if (adds.isNotEmpty()) manifest.srcFile(rootProject.file(adds[0]))
            }
        }
    }

    // Play's per-app language setting needs every language in the base APK rather than in language splits.
    bundle {
        language {
            enableSplit = false
        }
    }

    // No Google-only dependency blob and no git details in the APK: F-Droid requires the first, and both keep the
    // fdroid APK the same whoever builds it (F-Droid's reproducible build compares its APK with the one on GitHub).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            vcsInfo.include = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    buildFeatures {
        buildConfig = false
    }
}

androidComponents {
    onVariants { variant ->
        if (variant.flavorName == "play") {
            variant.packaging.jniLibs.excludes.addAll(playLeavesOut.map { "**/$it" })
        }
    }
}

dependencies {
    // The storage rewrite's rules are tested on the JVM (app/src/test), not on a phone.
    testImplementation("junit:junit:4.13.2")
    // A real SQLite on the JVM, so the stores' own DDL and statements are parsed by an engine instead of a
    // fake that dispatches on SQL text. Test-only: it never reaches the APK.
    testImplementation("org.xerial:sqlite-jdbc:3.55.0.0")
    // The merged OmniRoute code is suspend all the way down (ShellBackend, the proxy). This is the Android
    // dispatcher artifact: it carries Dispatchers.Main (kotlinx.coroutines.android.HandlerContext), which
    // kotlinx-coroutines-core alone does not. Two dependencies, no androidx, +1.38 MiB on the phone APK.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
