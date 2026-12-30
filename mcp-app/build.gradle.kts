plugins {
    id("com.android.application")
}

// Buddy MCP, the companion app that lends the phone's screen to Buddy Code. Like the other apps it takes its version
// from BuildInfo.java and its folders from tools/editions.list (read in the root build.gradle.kts), as the phone build
// (APP=mcp ./build.sh) does.
val buildInfo = rootProject.file("app/src/main/java/app/buddy/assistant/BuildInfo.java").readText()
val appVersionName = Regex("""VERSION = "([^"]+)"""").find(buildInfo)!!.groupValues[1]
val appVersionCode = Regex("""VERSION_CODE = (\d+)""").find(buildInfo)!!.groupValues[1].toInt()

@Suppress("UNCHECKED_CAST")
val editionId = rootProject.extra["editionId"] as (String) -> String
@Suppress("UNCHECKED_CAST")
val editionMinSdk = rootProject.extra["editionMinSdk"] as (String) -> Int
@Suppress("UNCHECKED_CAST")
val editionPaths = rootProject.extra["editionPaths"] as (String, String) -> List<String>
@Suppress("UNCHECKED_CAST")
val editionPicks = rootProject.extra["editionPicks"] as (String) -> List<Pair<String, List<String>>>
fun paths(kind: String) = editionPaths(kind, "mcp")
// sets a source folder set to exactly these repository paths
fun com.android.build.api.dsl.AndroidSourceDirectorySet.only(paths: List<String>) {
    directories.clear()
    directories.addAll(paths.map { rootProject.file(it).path })
}
for (kind in listOf("manifest-add", "engine")) {
    if (paths(kind).isNotEmpty()) throw GradleException("tools/editions.list: $kind for mcp isn't built here")
}
// A picked file that's missing would leave the app without it, unnoticed until it runs.
val picks = editionPicks("mcp").flatMap { (folder, files) -> files.map { rootProject.file("$folder/$it") to it } }
for ((file, path) in picks) {
    if (!file.isFile) throw GradleException("tools/editions.list: assets-pick file $path is missing")
}

// Copies the files the list picks for Buddy MCP into one folder, each at its path under the folder it was picked
// from, as build.sh stages them: Buddy MCP needs the fonts and licence notices, not the rest of Buddy's assets.
abstract class StagePickedAssets : Sync() {
    @get:OutputDirectory
    abstract val staged: DirectoryProperty
}

android {
    namespace = "app.buddy.assistant"
    compileSdk = 36

    defaultConfig {
        applicationId = editionId("mcp")
        minSdk = editionMinSdk("mcp")
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    // Signed with the full Buddy's release key, from the same environment variables (GitHub Actions secrets).
    // Without them, assembleRelease produces an unsigned APK.
    val keystorePath = System.getenv("BUDDY_KEYSTORE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("BUDDY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BUDDY_KEY_ALIAS") ?: "buddy"
                keyPassword = System.getenv("BUDDY_KEY_PASSWORD") ?: System.getenv("BUDDY_KEYSTORE_PASSWORD")
            }
        }
    }

    sourceSets {
        getByName("main") {
            java.only(paths("java"))
            kotlin.only(paths("java"))
            res.only(paths("res"))
            // the picked files come in through StagePickedAssets
            assets.only(paths("assets"))
            jniLibs.only(paths("jnilibs"))
            val base = paths("manifest")
            if (base.size != 1) throw GradleException("tools/editions.list: mcp needs one manifest")
            manifest.srcFile(rootProject.file(base[0]))
        }
        // There are no flavours here, and one source set may not have a text twice: a build type's resources go over
        // main's, as aapt2's -R does on the phone.
        for (type in listOf("debug", "release")) getByName(type) { res.only(paths("res-overlay")) }
    }

    // As for the full Buddy: no dependency blob and no git details, so the APK is the same whoever builds it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            vcsInfo.include = false
            signingConfig = signingConfigs.findByName("release")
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
        val name = "stage${variant.name.replaceFirstChar { it.uppercase() }}PickedAssets"
        val stage = tasks.register<StagePickedAssets>(name) {
            for ((file, path) in picks) {
                from(file) { into(path.substringBeforeLast('/', "")) }
            }
            into(staged)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(stage, StagePickedAssets::staged)
    }
}

dependencies {
    // :mcp compiles app/src/main/java as well, and that shared tree uses coroutines (TurnRunner, ActivityQueue,
    // HttpTurnPort). The dependency has to be on this module's classpath too, not only on :app's.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
