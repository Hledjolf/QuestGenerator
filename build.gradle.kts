// QuestGenerator: a game-agnostic core plus one adapter per game.
// core/ is plain Java compiled for Java 17; adapters/hytale/ is the Hytale plugin on Java 25.
// The layout and the checks follow CommandDeck's (read as a pattern, not a dependency).
plugins { base }

val releaseVersion = "1.0.0"
version = if (hasProperty("releaseBuild")) releaseVersion else "$releaseVersion-dev"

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

tasks.named("check") {
    dependsOn(subprojects.map { it.tasks.named("check") })
    dependsOn(checkAdapterBoundary)
    dependsOn(checkAdapterIsolation)
}

// ---------------------------------------------------------------------------------------------------------
// The published set: what goes out on the mod sites and into the public repository (MOD-FOLDER-STANDARD.md,
// "Public repositories"). Everything else here (the design, messages, tools and their scripts, tests, fixtures,
// playtest plans, the hand-over bundle, the store-page kit) stays private.
// ---------------------------------------------------------------------------------------------------------
val publishedRoots = listOf("core/src/main", "adapters/hytale/src/main", "gradle")
val publishedFiles = listOf("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat",
    "core/build.gradle.kts", "adapters/hytale/build.gradle.kts", "LICENSE", "README.md", "CHANGELOG.md", ".gitattributes",
    "docs/quest-format.schema.json")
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
            Regex("""\b(GO|UME|CD|CS|QG|HM|HT|BFX|RM|RS|MSM)-D?[0-9]{3}\b"""))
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
// release: `gradlew --no-daemon release` runs the build again as version <releaseVersion> (no -dev), runs check on
// it, verifies the jar, and copies the upload files into release/<version>/: the jar (CurseForge) and a zip with
// the jar, README.md, LICENSE and CHANGELOG.md (Nexus). The normal build stays <releaseVersion>-dev.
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
val releaseDir = layout.projectDirectory.dir("release/$releaseVersion")

// checkReleaseJar: the jar says the release version, carries the license, and has no playtest plans.
val checkReleaseJar = tasks.register("checkReleaseJar") {
    group = "verification"
    description = "Fails if the release jar has the wrong version, no LICENSE, or development files."
    dependsOn(hytaleJar)
    val jarFile = hytaleJar.flatMap { it.archiveFile }
    val expected = version.toString()
    doLast {
        if (expected.endsWith("-dev")) throw GradleException("checkReleaseJar runs only in a release build (gradlew release)")
        java.util.zip.ZipFile(jarFile.get().asFile).use { zf ->
            val names = zf.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
            for (n in listOf("LICENSE", "manifest.json", "questgenerator/hytale/QuestGeneratorPlugin.class")) {
                if (n !in names) throw GradleException("The release jar has no $n")
            }
            val extra = names.filter { it.startsWith("playtest/") }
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
