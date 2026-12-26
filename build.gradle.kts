plugins {
    id("com.android.application") version "9.4.1" apply false
}

// tools/editions.list is the one list of what goes into each app: the full Buddy (github, fdroid), Buddy Code (play),
// Buddy MCP (mcp) and the watch app (watch, and watch-play for Google Play). build.sh and tools/check.sh read it through tools/editions.py; the app,
// mcp-app and watch-app modules read it through the functions below, so the phone build and Gradle take the same
// folders. It is checked here as tools/editions.py checks it, because a typo that Gradle skipped quietly would leave a
// folder out of only one build.
val editionKinds = setOf(
    "java", "java-debug", "res", "res-overlay", "assets", "assets-pick", "manifest", "manifest-add", "jnilibs", "engine",
)
val editionRows: List<List<String>> = file("tools/editions.list").readLines()
    .map { it.substringBefore('#').trim() }
    .filter { it.isNotEmpty() }
    .map { it.split(Regex("""\s+""")) }
// the lines that give one app one value, rather than a path to several apps
val editionValues = setOf("id", "apk", "min-sdk", "code-add")
val editionIds: Map<String, String> =
    editionRows.filter { it[0] == "id" && it.size == 3 }.associate { it[1] to it[2] }
for (row in editionRows) {
    val line = row.joinToString(" ")
    when {
        row[0] in editionValues && row.size != 3 ->
            throw GradleException("tools/editions.list: '${row[0]}' takes an app and one value: $line")
        row[0] in editionValues -> {}
        row[0] !in editionKinds -> throw GradleException("tools/editions.list: unknown kind '${row[0]}': $line")
        row.size < 3 || row.drop(2).none { it in editionIds } ->
            throw GradleException("tools/editions.list: no app named on the line: $line")
        row[0] != "assets-pick" && row.drop(2).any { it !in editionIds } ->
            throw GradleException("tools/editions.list: unknown app on the line: $line")
    }
}

// editionId(app): the application id
extra["editionId"] = { app: String ->
    editionIds[app] ?: throw GradleException("tools/editions.list: no id line for $app")
}
// editionMinSdk(app): the oldest API level the app runs on
extra["editionMinSdk"] = { app: String ->
    editionRows.firstOrNull { it[0] == "min-sdk" && it[1] == app }?.get(2)?.toInt()
        ?: throw GradleException("tools/editions.list: no min-sdk line for $app")
}
// editionCodeAdd(app): what its version code has on top of BuildInfo's VERSION_CODE
extra["editionCodeAdd"] = { app: String ->
    editionRows.firstOrNull { it[0] == "code-add" && it[1] == app }?.get(2)?.toInt() ?: 0
}
// editionPaths(kind, app): the paths of that kind for the app, relative to the repository root, in list order. A
// path that doesn't exist yet is kept: Gradle skips missing folders by itself.
extra["editionPaths"] = { kind: String, app: String ->
    editionRows.filter { it[0] == kind && app in it.drop(2) }.map { it[1] }
}
// editionPicks(app): the assets-pick lines for the app, each as its folder and the files it picks from that folder
extra["editionPicks"] = { app: String ->
    editionRows.filter { it[0] == "assets-pick" && app in it.drop(2) }
        .map { row -> row[1] to row.drop(2).filter { it !in editionIds } }
}
