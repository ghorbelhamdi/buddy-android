pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "buddy"
include(":app")
// Buddy MCP, the companion app. Its folder is mcp-app/ rather than anything under mcp-bridge/, which F-Droid's recipe
// deletes before building; a checkout without it still builds the full Buddy and Buddy Code.
if (file("mcp-app").isDirectory) {
    include(":mcp")
    project(":mcp").projectDir = file("mcp-app")
}
// Buddy's app for a watch, which a checkout can lack too.
if (file("watch-app").isDirectory) {
    include(":watch")
    project(":watch").projectDir = file("watch-app")
}
