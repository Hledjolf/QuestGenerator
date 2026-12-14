// The Hytale plugin. The server jar and CommandDeck's jar are APIs: compile-only, never bundled.
// The game-agnostic core is merged into the plugin jar, so server owners install a single file.
// Generous Operator is required: its API jar is compiled against for the quest-item slot (QuestItemSlot,
// the only class naming its registration types); gifts still go through Rewards' reflection. Hal's Mapper and
// BuffEffects are optional, each named by one class only.
val hytaleServerJar = (findProperty("hytaleServerJar") as String?)
    ?: "${System.getenv("APPDATA")}/Hytale/install/release/package/game/latest/Server/HytaleServer.jar"
// CommandDeck 1.4 (the shared condition library, and the event bus, which 1.3 doesn't have: only EventBus names it,
// which the manifest requires since 1.1.0): its 1.4.1 release, for the loot rules.
val commandDeckJar = (findProperty("commandDeckJar") as String?)
    ?: rootProject.file("../CommandDeck/release/1.4.1/CommandDeck-1.4.1.jar").path
// BuffEffects 1.0.1 (boons, boons.md; its light fix and short-hex colours): its API is compiled against, never bundled; it's an optional dependency, and
// every reference to it is in one class (Boons) that's touched only once BuffEffects is loaded (its api-java.md).
val buffEffectsJar = (findProperty("buffEffectsJar") as String?)
    ?: rootProject.file("../BuffEffects/release/1.0.1/BuffEffects-1.0.1.jar").path
// Hal's Mapper's places contract (halsmapper.places 1.0, stable since 2026-11-18): its separate API jar,
// from its 1.0.0 release folder (contract section 2, sha256 6ec31412...), never its build folder. Optional at
// run time; only HalsMapperPlaces names it.
val halsMapperApiJar = (findProperty("halsMapperApiJar") as String?)
    ?: rootProject.file("../HalsMapper/release/1.0.0/HalsMapper-api-1.0.0.jar").path
// Generous Operator 1.1: its 1.1.0 release, never bundled.
val generousOperatorJar = (findProperty("generousOperatorJar") as String?)
    ?: rootProject.file("../GenerousOperator/release/1.1.0/GenerousOperator-1.1.0.jar").path

dependencies {
    "implementation"(project(":core"))
    "compileOnly"(files(hytaleServerJar, commandDeckJar, buffEffectsJar, halsMapperApiJar, generousOperatorJar))
    "testImplementation"(files(hytaleServerJar, commandDeckJar, buffEffectsJar, halsMapperApiJar, generousOperatorJar))
    // QuestSchemaTest: docs/quest-format.schema.json against every shipped quest file. Tests only, never bundled.
    "testImplementation"("com.networknt:json-schema-validator:1.5.6")
}

// The manifest's version: "1.0.1" for a release, "1.0.1+dev.<n>" otherwise ("-dev" would rank below the release).
val manifestVersion = rootProject.version.toString()

// Generous Operator is required, in dev builds too since its manifest dropped QuestGenerator: an
// edge each way, even an optional one, is a cycle that stops the server booting.
val goEntry = "\"Hledjolf:GenerousOperator\": \">=1.1.0\", "
val goOptionalEntry = ""

tasks.named<ProcessResources>("processResources") {
    inputs.property("version", manifestVersion)
    inputs.property("goEntry", goEntry)
    inputs.property("goOptionalEntry", goOptionalEntry)
    filesMatching("manifest.json") { expand("version" to manifestVersion, "goRequired" to goEntry, "goOptional" to goOptionalEntry) }
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("QuestGenerator")
    destinationDirectory.set(rootProject.layout.buildDirectory.dir("mods"))
    from(project(":core").extensions.getByType<SourceSetContainer>()["main"].output)
    // `java -jar QuestGenerator.jar <mod>` checks a mod's quest files; it needs no game.
    manifest { attributes("Main-Class" to "questgenerator.hytale.check.CheckMain") }
    if (rootProject.file("LICENSE").exists()) from(rootProject.file("LICENSE"))
    // The playtest plans are for dev builds only; a release jar never carries them.
    if (rootProject.hasProperty("releaseBuild")) exclude("playtest/**")
    else from(rootProject.tasks.named("buildRecord"))
}

// The Guide and First Steps, handed over to HytaleTutorial: the adapter's tests still play them,
// as HytaleTutorial's mod, so the hand-over bundle keeps working with this QuestGenerator.
the<SourceSetContainer>()["test"].resources.srcDir(rootProject.file("handover/hytaletutorial/resources"))

// docs/commands.json, the command list for ModUpdateAutomater's Commands tab, from the same list /quest help prints
// (CommandList). Run on its own, or by the tool "commands" in tools/mua-tools.json; not part of build, so a build
// leaves the tree as it found it.
tasks.register<JavaExec>("commandsList") {
    description = "Writes docs/commands.json from the /quest forms in CommandList."
    classpath = project.the<SourceSetContainer>()["main"].runtimeClasspath
    javaLauncher.set(project.the<JavaToolchainService>().launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    mainClass.set("questgenerator.hytale.CommandList")
    args(project.version.toString(), rootProject.file("docs/commands.json").path)
}
