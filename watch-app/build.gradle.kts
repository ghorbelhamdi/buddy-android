plugins {
    id("com.android.application")
}

// Buddy's app for a watch, for GitHub (watch in tools/editions.list) and for Google Play (watch-play). Like the other apps it takes its version from BuildInfo.java and its folders from
// tools/editions.list (read in the root build.gradle.kts), as the phone build (APP=watch ./build.sh, APP=watch-play) does.
val buildInfo = rootProject.file("app/src/main/java/app/buddy/assistant/BuildInfo.java").readText()
val appVersionName = Regex("""VERSION = "([^"]+)"""").find(buildInfo)!!.groupValues[1]
val appVersionCode = Regex("""VERSION_CODE = (\d+)""").find(buildInfo)!!.groupValues[1].toInt()

@Suppress("UNCHECKED_CAST")
val editionId = rootProject.extra["editionId"] as (String) -> String
@Suppress("UNCHECKED_CAST")
val editionMinSdk = rootProject.extra["editionMinSdk"] as (String) -> Int
@Suppress("UNCHECKED_CAST")
val editionCodeAdd = rootProject.extra["editionCodeAdd"] as (String) -> Int
@Suppress("UNCHECKED_CAST")
val editionPaths = rootProject.extra["editionPaths"] as (String, String) -> List<String>
fun paths(kind: String) = editionPaths(kind, "watch")
// sets a source folder set to exactly these repository paths
fun com.android.build.api.dsl.AndroidSourceDirectorySet.only(paths: List<String>) {
    directories.clear()
    directories.addAll(paths.map { rootProject.file(it).path })
}
for (app in listOf("watch", "watch-play")) for (kind in listOf("assets-pick", "manifest-add", "jnilibs", "engine")) {
    if (editionPaths(kind, app).isNotEmpty()) throw GradleException("tools/editions.list: $kind for $app isn't built here")
}
// Google Play's differs only in its res-overlay, its id, its version code and its key
for (kind in listOf("java", "java-debug", "res", "assets", "manifest")) {
    if (paths(kind) != editionPaths(kind, "watch-play")) {
        throw GradleException("tools/editions.list: $kind of watch and watch-play differ, which isn't built here")
    }
}
if (paths("res-overlay").isNotEmpty() || editionMinSdk("watch") != editionMinSdk("watch-play")) {
    throw GradleException("tools/editions.list: watch has a res-overlay, or another min-sdk than watch-play: not built here")
}

android {
    namespace = "app.buddy.assistant"
    compileSdk = 36

    defaultConfig {
        minSdk = editionMinSdk("watch")
        targetSdk = 36
        versionName = appVersionName
    }

    // The keys come from the same environment variables (GitHub Actions secrets) as in app/build.gradle.kts. Without them,
    // assembleGithubRelease produces an unsigned APK.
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

    // github: buddy-watch.apk in the releases on GitHub, signed with the full Buddy's release key.
    // play: a part of Buddy Code on Google Play, uploaded by hand as an AAB of its own, with that app's id and key. A
    // version code counts there for the phone's AAB too, so this one has a range of its own (tools/editions.list).
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            applicationId = editionId("watch")
            versionCode = appVersionCode + editionCodeAdd("watch")
            signingConfig = signingConfigs.findByName("release")
        }
        create("play") {
            dimension = "store"
            applicationId = editionId("watch-play")
            versionCode = appVersionCode + editionCodeAdd("watch-play")
            // (as for the phone's AAB: the release key until the upload key's secrets exist)
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.findByName("release")
        }
    }

    sourceSets {
        getByName("main") {
            java.only(paths("java"))
            kotlin.only(paths("java"))
            res.only(paths("res"))
            assets.only(paths("assets"))
            val base = paths("manifest")
            if (base.size != 1) throw GradleException("tools/editions.list: watch needs one manifest")
            manifest.srcFile(rootProject.file(base[0]))
        }
        getByName("play") { res.only(editionPaths("res-overlay", "watch-play")) }
        // what BUDDY_DEBUG=1 adds on the phone; never in a release (tools/guard.py looks)
        getByName("debug") { java.only(paths("java-debug")); kotlin.only(paths("java-debug")) }
    }

    // As for Buddy Code on the phone: every language comes with the app
    bundle {
        language {
            enableSplit = false
        }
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
