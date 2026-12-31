// QuestGenerator: a game-agnostic core plus one adapter per game.
// core/ is plain Java compiled for Java 17; adapters/hytale/ is the Hytale plugin on Java 25.
// The layout and the checks follow CommandDeck's (read as a pattern, not a dependency).
plugins { base }

val releaseVersion = "1.2.2"
// ---- Dev build version, the same block as the ecosystem's other mods. An unreleased build is
// <releaseVersion>+dev.<commit count>, worked out from git when the build runs. The commit, whether it's dirty, and
// the build time go in build.json inside the jar. Dirty means uncommitted changes to tracked files, other than the
// playtest notes (the ready step writes a line there). Outside a git checkout the version is <releaseVersion>+dev.
val playtestNotes = "PLAY" + "TEST.md"
val isReleaseBuild = hasProperty("releaseBuild")
fun git(vararg args: String): String? = try {
    val p = ProcessBuilder("git", *args).directory(rootDir).redirectErrorStream(false).start()
    val out = p.inputStream.bufferedReader().readText().trim()
    if (p.waitFor() == 0) out else null
} catch (e: Exception) { null }
val devCount = git("rev-list", "--count", "HEAD")
val devCommit = git("rev-parse", "--short", "HEAD")
val devDirty = git("status", "--porcelain", "--untracked-files=no", "--", ".", ":(exclude)" + playtestNotes)
    ?.isNotEmpty() ?: false
version = if (isReleaseBuild) releaseVersion else if (devCount == null) "$releaseVersion+dev" else "$releaseVersion+dev.$devCount"
extra["isReleaseBuild"] = isReleaseBuild
extra["jarVersion"] = version.toString()
fun jsonText(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
// The build record without its tests; the ready step adds them to the frozen copy.
fun buildRecordText(tests: String?) = "{\"version\": ${jsonText(version.toString())}, \"commit\": ${jsonText(devCommit ?: "unknown")}, " +
    "\"dirty\": $devDirty, \"built\": ${jsonText(java.time.OffsetDateTime.now().withNano(0).toString())}" +
    (if (tests != null) ", \"tests\": $tests" else "") + "}\n"
val buildRecord = tasks.register("buildRecord") {
    description = "Writes build.json (version, commit, dirty, built) for the dev jar."
    val out = layout.buildDirectory.dir("build-record")
    inputs.property("version", version.toString())
    inputs.property("commit", devCommit ?: "unknown")
    inputs.property("dirty", devDirty)
    outputs.dir(out)
    onlyIf { !isReleaseBuild }
    doLast { out.get().file("build.json").asFile.writeText(buildRecordText(null)) }
}
// ---- end of the dev build version block

subprojects {
    version = rootProject.version
    apply(plugin = "java")
    repositories { mavenCentral() }

    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(25))
    }

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:all,-serial", "-Werror"))
    }

    dependencies {
        "testImplementation"("org.junit.jupiter:junit-jupiter:5.11.4")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher:1.11.4")
    }
    tasks.withType<Test> {
        useJUnitPlatform()
        testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    }
}

// ---------------------------------------------------------------------------------------------------------
// checkAdapterBoundary: core/ is game-agnostic and plain, so it translates to C#, C++ and Lua. No file under
// core/ may name a game API or use reflection. Its main code keeps to questgenerator.*, java.lang and java.util
// (not java.util's concurrent or regex packages, Random or Scanner), and uses no regular expressions.
// ---------------------------------------------------------------------------------------------------------
val checkAdapterBoundary = tasks.register("checkAdapterBoundary") {
    group = "verification"
    description = "Fails if any file under core/ uses a game API, reflection or a class off the allow-list."
    val sources = fileTree("core") { include("**/*.java"); exclude("build/**") }
    inputs.files(sources)
    doLast {
        val banned = listOf("com.hypixel", "necesse.", "java.lang.reflect", "getDeclaredField", "getDeclaredMethod", "Class.forName")
        val offenders = sources.files.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> banned.any { l.contains(it) } }
                .map { (i, l) -> " - ${f.relativeTo(projectDir)}:${i + 1}: ${l.trim()}" }
        }
        val main = fileTree("core/src/main") { include("**/*.java") }.files
        val outside = Regex("""\bjava\.(?!util\.|lang\.)[a-z]+|\bjavax?\.util\.(concurrent|regex)\b|\bjava\.util\.(Random|Scanner)\b""")
        val importLine = Regex("""^import\s+(static\s+)?([\w.]+)""")
        val regexCalls = Regex("""\.(matches|split|replaceAll|replaceFirst)\(|\bPattern\.""")
        val allowed = main.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) ->
                val imp = importLine.find(l.trim())?.groupValues?.get(2)
                (imp != null && !imp.startsWith("questgenerator.") && !imp.startsWith("java.util.") && !imp.startsWith("java.lang."))
                    || outside.containsMatchIn(l) || regexCalls.containsMatchIn(l)
            }.map { (i, l) -> " - ${f.relativeTo(projectDir)}:${i + 1}: ${l.trim()}" }
        }
        val all = offenders + allowed
        if (all.isNotEmpty()) throw GradleException("Game API, reflection or a class off the allow-list in core:\n" + all.joinToString("\n"))
    }
}

// ---------------------------------------------------------------------------------------------------------
// checkAdapterIsolation: an adapter depends on core, never on another adapter (MOD-FOLDER-STANDARD.md,
// "Several games in one mod"). Checks both the build files and the imports.
// ---------------------------------------------------------------------------------------------------------
val checkAdapterIsolation = tasks.register("checkAdapterIsolation") {
    group = "verification"
    description = "Fails if one game's adapter depends on or imports another game's adapter."
    val adapterDirs = file("adapters").listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()
    doLast {
        val games = adapterDirs.map { it.name }
        val problems = mutableListOf<String>()
        for (dir in adapterDirs) {
            val others = games.filter { it != dir.name }
            val buildFile = File(dir, "build.gradle.kts")
            if (buildFile.isFile) {
                buildFile.readLines().withIndex().filter { (_, l) -> others.any { l.contains(":adapters:$it") } }
                    .forEach { (i, l) -> problems += " - ${buildFile.relativeTo(projectDir)}:${i + 1}: ${l.trim()}" }
            }
            dir.walkTopDown().filter { it.isFile && it.extension == "java" && !it.path.contains("${File.separator}build${File.separator}") }.forEach { f ->
                f.readLines().withIndex().filter { (_, l) -> others.any { l.trim().startsWith("import questgenerator.$it.") } }
                    .forEach { (i, l) -> problems += " - ${f.relativeTo(projectDir)}:${i + 1}: ${l.trim()}" }
            }
        }
        if (problems.isNotEmpty()) throw GradleException("An adapter uses another adapter:\n" + problems.joinToString("\n"))
    }
}

// ---------------------------------------------------------------------------------------------------------
// checkThinAdapter: the core is the mod; an adapter is a translator. It reads the game and acts on it, and makes
// no quest decision: the core's Director decides what a quest does in the world, through the Game interface. In
// practice an adapter class names no quest model type (questgenerator.model) beyond the values it only passes
// through. The list below names what each class may still name; it shrinks as the windows, commands and dialogue
// move into the core, and never grows. The adapter's Game (HytaleHost) names none.
// ---------------------------------------------------------------------------------------------------------
val checkThinAdapter = tasks.register("checkThinAdapter") {
    group = "verification"
    description = "Fails if an adapter class names a quest model type it isn't listed as passing through."
    val sources = fileTree("adapters") { include("*/src/main/java/**/*.java") }
    inputs.files(sources)
    doLast {
        val passThrough = mapOf(
            // Givers: placed in the world and known by their role (the dialogue's move into the core).
            "QuestGeneratorPlugin" to setOf("Giver"),
            "Guide" to setOf("Giver"),
            "Conversations" to setOf("Giver"),
            // Commands: /quest and a pack's root (command parsing's move into the core).
            "QuestCommand" to setOf("Quest", "Step"),
            "PackCommand" to setOf("Quest"),
        )
        val never = setOf("HytaleHost")
        val named = Regex("""\bquestgenerator\.model\.(\w+|\*)""")
        val problems = sources.files.sortedBy { it.path }.flatMap { f ->
            val allowed = if (f.nameWithoutExtension in never) emptySet() else passThrough[f.nameWithoutExtension] ?: emptySet()
            f.readLines().withIndex().flatMap { (i, l) ->
                named.findAll(l).map { it.groupValues[1] }.filter { it !in allowed }
                    .map { " - ${f.relativeTo(projectDir)}:${i + 1}: questgenerator.model.$it" }.toList()
            }
        }
        if (problems.isNotEmpty()) throw GradleException("An adapter class makes quest decisions (it names the quest model; the core's Director should decide):\n" + problems.joinToString("\n"))
    }
}

tasks.named("check") {
    dependsOn(subprojects.map { it.tasks.named("check") })
    dependsOn(checkAdapterBoundary)
    dependsOn(checkAdapterIsolation)
    dependsOn(checkThinAdapter)
}

// ---- Ready builds, the same block as the ecosystem's other mods: when check passes on a clean tree, the dev jar is
// copied to playtest/jars/ with its record beside it, and the playtest notes' third line says which. A dirty build, a
// release build, or a run whose tests failed or didn't run is never ready.
val readyJar = project(":adapters:hytale").tasks.named<Jar>("jar")
val readyProjects = allprojects.filter { it.path != ":probe" && !it.name.startsWith("fixture-") }
val markReady = tasks.register("markReady") {
    group = "verification"
    description = "Freezes a clean, tested dev jar in playtest/jars/ and writes ready: <version>."
    dependsOn(readyJar, buildRecord)
    // It reads the test reports: so this run's tests, never an earlier run's left on disk.
    dependsOn(allprojects.map { p -> p.tasks.withType<Test>() })
    onlyIf { !isReleaseBuild }
    doLast {
        val testTasks = readyProjects.flatMap { it.tasks.withType<Test>().toList() }
        val notRun = testTasks.filter { !gradle.taskGraph.hasTask(it) }
        val why = when {
            devDirty -> "uncommitted changes"
            devCommit == null -> "not a git checkout"
            testTasks.isEmpty() -> "no tests"
            notRun.isNotEmpty() -> "tests didn't run: " + notRun.joinToString(", ") { it.path }
            else -> null
        }
        if (why != null) { logger.lifecycle("markReady: not ready ($why)"); return@doLast }
        var passed = 0; var failed = 0
        for (t in testTasks) {
            val dir = t.reports.junitXml.outputLocation.get().asFile
            dir.listFiles { f -> f.name.startsWith("TEST-") && f.name.endsWith(".xml") }?.forEach { f ->
                val head = Regex("<testsuite [^>]*>").find(f.readText())?.value ?: return@forEach
                fun attr(n: String) = Regex("""\b$n="(\d+)"""").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                failed += attr("failures") + attr("errors")
                passed += attr("tests") - attr("failures") - attr("errors") - attr("skipped")
            }
        }
        if (failed > 0 || passed == 0) { logger.lifecycle("markReady: not ready ($passed passed, $failed failed)"); return@doLast }
        val record = buildRecordText("{\"passed\": $passed, \"failed\": 0}")
        val jar = readyJar.get().archiveFile.get().asFile
        val jarsDir = file("playtest/jars").apply { mkdirs() }
        val frozen = File(jarsDir, jar.name)
        java.util.zip.ZipFile(jar).use { zin ->
            java.util.zip.ZipOutputStream(frozen.outputStream()).use { zout ->
                for (e in zin.entries()) {
                    zout.putNextEntry(java.util.zip.ZipEntry(e.name).apply { time = e.time })
                    if (e.name == "build.json") zout.write(record.toByteArray()) else zin.getInputStream(e).use { it.copyTo(zout) }
                    zout.closeEntry()
                }
            }
        }
        File(jarsDir, jar.name + ".json").writeText(record)
        val playtest = file(playtestNotes)
        if (playtest.isFile) {
            val lines = playtest.readLines().toMutableList()
            val line = "ready: $version"
            if (lines.size >= 3 && lines[2].startsWith("ready:")) lines[2] = line else lines.add(minOf(2, lines.size), line)
            playtest.writeText(lines.joinToString("\n") + "\n")
        }
        logger.lifecycle("markReady: $version is ready ($passed tests passed): playtest/jars/${jar.name}")
    }
}
tasks.named("check") { finalizedBy(markReady) }

// The window files' check (checkUi) is a private tool's, in tools/: the public build has no such file.
file("tools/check-ui.gradle.kts").takeIf { it.isFile }?.let { apply(from = it) }
// A build whose published text shows the decision process isn't ready (MOD-FOLDER-STANDARD.md, "Our decision process").
markReady.configure { dependsOn("checkNoPrivateRefs") }
gradle.projectsEvaluated {
    markReady.configure {
        mustRunAfter(readyProjects.flatMap { it.tasks.withType<Test>().toList() })
        mustRunAfter(subprojects.mapNotNull { it.tasks.findByName("check") })
    }
}
// ---- end of the ready builds block

// ---------------------------------------------------------------------------------------------------------
// The published set: what goes out on the mod sites and into the public repository (MOD-FOLDER-STANDARD.md,
// "Public repositories"). Everything else here (the design, messages, tools and their scripts, tests, fixtures,
// playtest plans, the hand-over bundle, the store-page kit) stays private.
// ---------------------------------------------------------------------------------------------------------
val publishedRoots = listOf("core/src/main", "adapters/hytale/src/main", "gradle", "docs/examples")
val publishedFiles = listOf("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat",
    "core/build.gradle.kts", "adapters/hytale/build.gradle.kts", "LICENSE", "README.md", "CHANGELOG.md", ".gitattributes",
    "docs/quest-format.schema.json", "docs/quest-format.md", "docs/AUTHORING.md", "docs/template-format.md")
/** Not published although under a published root: the playtest plans ship only in dev builds. */
val unpublished = listOf("adapters/hytale/src/main/resources/playtest/")

fun publishedSet(): List<File> =
    publishedFiles.map { File(projectDir, it) }.filter { it.isFile } +
        publishedRoots.flatMap { r -> File(projectDir, r).walkTopDown().filter { it.isFile }.toList() }
            .filter { f -> unpublished.none { f.relativeTo(projectDir).invariantSeparatorsPath.startsWith(it) } }

// checkNoPrivateRefs: no published file names the author, a path on the build machine, the private material or a
// message id. The words are assembled from parts so this file doesn't match itself.
val checkNoPrivateRefs = tasks.register("checkNoPrivateRefs") {
    group = "verification"
    description = "Fails if a published file names the author, a local path, the private notes or a message id."
    doLast {
        val words = listOf(Regex("""\b""" + "J" + """im\b""", RegexOption.IGNORE_CASE), Regex("lue" + "bke", RegexOption.IGNORE_CASE),
            Regex("""[A-Z]:[\\/](Tools|Users|GitHubRepos)""", RegexOption.IGNORE_CASE), Regex("""\b""" + "com" + """ms[\\/]"""),
            Regex("""\b""" + "des" + """ign[\\/]"""), Regex("CLA" + """UDE\.md"""), Regex("PLAY" + """TEST\.md"""),
            Regex("""\b(GO|UME|CD|CS|QG|HM|HT|BFX|RM|RS|MSM)-D?[0-9]{3}\b"""),
            // The decision-process search the public export is checked with (MOD-FOLDER-STANDARD.md, "Our decision process").
            Regex("rat" + "if|" + "DECI" + """SIONS\.jsonl|\b[A-Z]{2,4}-D?""" + "C" + """[0-9]{3}\b""", RegexOption.IGNORE_CASE))
        val textExt = setOf("java", "json", "md", "txt", "kts", "properties", "ui", "lang", "bat", "")
        val hits = publishedSet().filter { it.extension.lowercase() in textExt }.flatMap { f ->
            f.readLines(Charsets.UTF_8).withIndex().filter { (_, l) -> words.any { it.containsMatchIn(l) } }
                .map { (i, l) -> " - ${f.relativeTo(projectDir).invariantSeparatorsPath}:${i + 1}: ${l.trim().take(160)}" }
        }
        if (hits.isNotEmpty()) throw GradleException("Published files name private material (${hits.size}):\n" + hits.joinToString("\n"))
    }
}

// exportPublic: copies the published set to build/public/, the tree the public repository is made from.
tasks.register<Sync>("exportPublic") {
    group = "distribution"
    description = "Copies only the published files to build/public/ (the public repository's tree)."
    dependsOn(checkNoPrivateRefs)
    into(layout.buildDirectory.dir("public"))
    from(projectDir) {
        include(publishedFiles)
        publishedRoots.forEach { include("$it/**") }
        unpublished.forEach { exclude("$it**") }
    }
    from(projectDir) {
        include(".gitignore-public")
        rename { ".gitignore" }
    }
    // Gradle leaves .gitattributes out of copies by default, so it's copied by hand.
    val target = layout.buildDirectory.dir("public")
    doLast { File(projectDir, ".gitattributes").copyTo(target.get().file(".gitattributes").asFile, overwrite = true) }
}

// ---------------------------------------------------------------------------------------------------------
// release: `gradlew --no-daemon release` runs the build again as version <releaseVersion> (no +dev), runs check on
// it, verifies the jar, and copies the upload files into release/<version>/: the jar (CurseForge) and a zip with
// the jar, README.md, LICENSE and CHANGELOG.md (Nexus). The normal build stays <releaseVersion>+dev.<n>.
// CHANGES.md and release.json are written by the Code session with the candidate.
// ---------------------------------------------------------------------------------------------------------
tasks.register<GradleBuild>("release") {
    group = "distribution"
    description = "Builds and checks version $releaseVersion and copies the jar and the zip to release/$releaseVersion/."
    dir = projectDir
    tasks = listOf("check", "checkNoPrivateRefs", "releaseFiles")
    startParameter.projectProperties = gradle.startParameter.projectProperties + mapOf("releaseBuild" to "true")
}

val hytaleJar = project(":adapters:hytale").tasks.named<Jar>("jar")
// -PreleaseTo=<folder> writes them there instead: a dry run, for example into build/.
val releaseDir = layout.projectDirectory.dir(findProperty("releaseTo")?.toString() ?: "release/$releaseVersion")

// checkReleaseJar: the jar says the release version, carries the license, and has no playtest plans.
val checkReleaseJar = tasks.register("checkReleaseJar") {
    group = "verification"
    description = "Fails if the release jar has the wrong version, no LICENSE, or development files."
    dependsOn(hytaleJar)
    val jarFile = hytaleJar.flatMap { it.archiveFile }
    val expected = version.toString()
    doLast {
        if (!isReleaseBuild) throw GradleException("checkReleaseJar runs only in a release build (gradlew release)")
        java.util.zip.ZipFile(jarFile.get().asFile).use { zf ->
            val names = zf.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
            for (n in listOf("LICENSE", "manifest.json", "questgenerator/hytale/QuestGeneratorPlugin.class")) {
                if (n !in names) throw GradleException("The release jar has no $n")
            }
            val extra = names.filter { it.startsWith("playtest/") || it == "build.json" }
            if (extra.isNotEmpty()) throw GradleException("The release jar has development files:\n" + extra.joinToString("\n") { " - $it" })
            val manifest = zf.getInputStream(zf.getEntry("manifest.json")).readBytes().toString(Charsets.UTF_8)
            if (!Regex(""""Version"\s*:\s*"${Regex.escape(expected)}"""").containsMatchIn(manifest)) {
                throw GradleException("manifest.json does not say Version $expected")
            }
        }
    }
}

val releaseZip = tasks.register<Zip>("releaseZip") {
    dependsOn(checkReleaseJar)
    archiveFileName.set("QuestGenerator-$version.zip")
    destinationDirectory.set(releaseDir)
    from(hytaleJar)
    from(layout.projectDirectory) { include("README.md", "LICENSE", "CHANGELOG.md") }
}

tasks.register<Copy>("releaseFiles") {
    group = "distribution"
    description = "Copies the checked release jar to release/<version>/ and makes the zip. Run through gradlew release."
    dependsOn(checkReleaseJar, releaseZip)
    mustRunAfter("check")
    from(hytaleJar)
    into(releaseDir)
}
