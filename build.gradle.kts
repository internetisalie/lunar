
import groovy.json.JsonOutput
import org.gradle.api.internal.tasks.testing.filter.DefaultTestFilter
import org.jetbrains.changelog.Changelog
import org.jetbrains.changelog.markdownToHTML
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("java") // Java support
    alias(libs.plugins.kotlin) // Kotlin support
    alias(libs.plugins.intelliJPlatform) // IntelliJ Platform Gradle Plugin
    alias(libs.plugins.changelog) // Gradle Changelog Plugin
    alias(libs.plugins.qodana) // Gradle Qodana Plugin
    alias(libs.plugins.kover) // Gradle Kover Plugin
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

// Compile with JDK 25: the 262 platform jars are class-file 69, which javac 21 cannot read.
// Emit Java 21 bytecode: the 261 platform is itself Java 21 bytecode, and pluginSinceBuild=261
// covers 2026.1 installs on a Java 21 runtime. Set per task: the extension-level jvmTarget
// misses the test compilations (MAINT-21 DR-10).
kotlin {
    jvmToolchain(25)
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
}

// Configure project's dependencies
repositories {
    mavenCentral()

    // IntelliJ Platform Gradle Plugin Repositories Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-gradle-intellij-plugin-repositories-extension.html
    intellijPlatform {
        defaultRepositories()
    }

    maven { url = uri("https://www.jetbrains.com/intellij-repository/releases") }
    maven { url = uri("https://packages.jetbrains.team/maven/p/ij/intellij-dependencies") }
}

sourceSets {
    main {
        java.srcDir("src/main/gen")
    }
    create("integrationTest") {
        compileClasspath += sourceSets.main.get().output
        runtimeClasspath += sourceSets.main.get().output
    }
    // Redis Docker integration tests — excluded from the `test` gate (RISK-R10).
    create("redisIntegrationTest") {
        compileClasspath += sourceSets.main.get().output + sourceSets.test.get().compileClasspath
        // The test source set's compile classpath is what carries the platform jars here: IJPGP
        // adds them to the `test` task, not to its runtimeClasspath, and these JUnit4 tests load
        // main classes that need them (BUG-17).
        runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().runtimeClasspath +
            sourceSets.test.get().compileClasspath
    }
}

val ktlintConfig = configurations.create("ktlint")
val integrationTestImplementation by configurations.getting {
    extendsFrom(configurations.testImplementation.get())
}
val redisIntegrationTestImplementation by configurations.getting {
    extendsFrom(configurations.testImplementation.get())
}

dependencies {
    ktlintConfig(libs.ktlint)
    testImplementation(libs.junit)
    testImplementation(libs.opentest4j)
    testImplementation(kotlin("test"))
    testImplementation("org.junit.vintage:junit-vintage-engine:5.9.2")
    // IDE-Starter's version comes from testFramework(TestFrameworkType.Starter) below, which pins it
    // to the target platform's build (BUG-524). It is declared here as well, unversioned, because
    // the Starter framework's own declaration excludes the platform jars, IntelliJ coroutines and
    // TeamCity service messages that the test JVM needs at runtime. Keep it off testImplementation:
    // its transitive platform jars shadowed the IDE's on the unit-test classpath (MAINT-21 DR-03).
    integrationTestImplementation("com.jetbrains.intellij.tools:ide-starter-junit5")
    integrationTestImplementation("org.junit.jupiter:junit-jupiter:5.9.2")
    integrationTestImplementation("org.kodein.di:kodein-di-jvm:7.20.2")
    intellijPlatform {
        create(providers.gradleProperty("platformType"), providers.gradleProperty("platformVersion"))
        bundledPlugins(
            providers.gradleProperty("platformBundledPlugins")
                .orNull
                .orEmpty()
                .split(',')
                .map(String::trim)
                .filter(String::isNotEmpty)
        )
        bundledModule("intellij.platform.coverage")
        bundledModule("intellij.platform.coverage.agent")
        bundledModule("intellij.spellchecker")
        // 262 moved the test-runner classes out of the core into content modules of the bundled
        // `intellij.testRunner.plugin`; 261 keeps them in the core. Compile-time only: at runtime
        // 262 adds intellij.platform.smRunner (which depends on testRunner) as an implicit
        // dependency of every non-bundled plugin (MAINT-21 DR-05).
        bundledModule("intellij.platform.testRunner")
        bundledModule("intellij.platform.smRunner")
        testFramework(TestFrameworkType.Platform)
        testFramework(TestFrameworkType.Plugin.Go)
        testFramework(TestFrameworkType.Starter, configurationName = "integrationTestImplementation")
    }
}

// Configure IntelliJ Platform Gradle Plugin - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-gradle-plugin-extension.html
intellijPlatform {
    // Don't pre-build the settings-search index: buildSearchableOptions launches a full headless IDE
    // and is flaky in CI/headless environments (it fails here for platform reasons even with a clean
    // plugin). It only pre-populates Settings search — the IDE builds that lazily at runtime — so it's
    // not worth gating the build on. Keep it off; the real gates are test/lintDocs/kover/integrationTest.
    buildSearchableOptions = false

    pluginConfiguration {
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")

        // Extract the plugin description from plugin-description.md and provide it for the plugin manifest
        description = providers.fileContents(layout.projectDirectory.file("plugin-description.md")).asText.map {
            markdownToHTML(it)
        }

        val changelog = project.changelog // local variable for configuration cache compatibility
        // Get the change notes for the built version. Prefer an exact section, then an [Unreleased]
        // section if present, then fall back to the latest (top) section. The fallback matters when
        // pluginVersion is overridden to a value with no CHANGELOG section (e.g. a release built from
        // a git tag via -PpluginVersion): getUnreleased() throws when there's no [Unreleased] header,
        // so guard it rather than let patchPluginXml fail.
        changeNotes = providers.gradleProperty("pluginVersion").map { pluginVersion ->
            with(changelog) {
                fitChangeNotes(
                    renderItem(
                        (getOrNull(pluginVersion) ?: runCatching { getUnreleased() }.getOrNull() ?: getLatest())
                            .withHeader(false)
                            .withEmptySections(false),
                        Changelog.OutputType.HTML,
                    ),
                )
            }
        }

        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = providers.gradleProperty("pluginUntilBuild")
        }
    }

    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        // The pluginVersion is based on the SemVer (https://semver.org) and supports pre-release labels, like 2.1.7-alpha.3
        // Specify pre-release label to publish the plugin in a custom Release Channel automatically. Read more:
        // https://plugins.jetbrains.com/docs/intellij/deployment.html#specifying-a-release-channel
        channels = providers.gradleProperty("pluginVersion").map { listOf(it.substringAfter('-', "").substringBefore('.').ifEmpty { "default" }) }
    }

    pluginVerification {
        // Binary compatibility, plus override-only and non-extendable usage, which Lunar has none of
        // (MAINT-44). Internal usage is checked against an allowlist by verifyPlugin's doLast below,
        // because the coverage overrides have no public replacement and failureLevel cannot exempt
        // them.
        failureLevel.set(
            listOf(
                VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
                VerifyPluginTask.FailureLevel.MISSING_DEPENDENCIES,
                VerifyPluginTask.FailureLevel.INVALID_PLUGIN,
                VerifyPluginTask.FailureLevel.OVERRIDE_ONLY_API_USAGES,
                VerifyPluginTask.FailureLevel.NON_EXTENDABLE_API_USAGES,
            ),
        )
        // The floor (pluginSinceBuild=261) and the compile platform, pinned: recommended() also
        // pulls the newest EAP, so its verdict would move with JetBrains' release calendar.
        // `-PverifyIde=<version>` verifies one of them: CI runs one matrix leg per IDE.
        ides {
            val verifiedVersions = listOf("2026.1.3", "2026.2.3")
            val requested = providers.gradleProperty("verifyIde").orNull
            check(requested == null || requested in verifiedVersions) {
                "verifyIde=$requested is not one of $verifiedVersions"
            }
            verifiedVersions
                .filter { requested == null || it == requested }
                .forEach { create(IntelliJPlatformType.GoLand, it) }
        }
    }
}

// The plugin built against platformVersion, run inside GoLand 2026.1.3 (the pluginSinceBuild floor)
// for live compatibility checks: `./gradlew runIde261`.
intellijPlatformTesting.runIde.register("runIde261") {
    type = IntelliJPlatformType.GoLand
    version = "2026.1.3"
}

// plugin.xml rejects a <change-notes> longer than 65535 characters (BUG-29), and a milestone block
// outgrows that as its patches add entries. Keep the newest whole entries and link the rest.
fun fitChangeNotes(html: String): String {
    val limit = 65_000
    if (html.length <= limit) return html
    val footer = "<p>Earlier changes: <a href=\"https://github.com/internetisalie/lunar/blob/main/CHANGELOG.md\">CHANGELOG.md</a></p>"
    val budget = limit - footer.length - "</ul>".length
    var depth = 0
    var cut = -1
    for (tag in Regex("</?(ul|ol|li)\\b[^>]*>").findAll(html)) {
        if (tag.range.last >= budget) break
        when {
            !tag.value.startsWith("</") && tag.groupValues[1] != "li" -> depth++
            tag.value.startsWith("</") && tag.groupValues[1] != "li" -> depth--
            tag.value == "</li>" && depth == 1 -> cut = tag.range.last + 1
        }
    }
    check(cut > 0) { "No whole change-notes entry fits in $limit characters" }
    return html.substring(0, cut) + "</ul>" + footer
}

// Gradle Changelog Plugin configuration.
changelog {
    // CHANGELOG.md uses milestone-style headers, e.g. `## [0.18] — MVP milestone & first tagged
    // release`. The plugin splits each header on runs of non-`[-+.0-9a-zA-Z]` characters and takes
    // the first token that FULLY matches this regex as the version key — so the `[]` brackets and
    // the ` — <title>` suffix are already stripped by the time the regex is applied (the token seen
    // here is bare, e.g. `0.18`). The default SEM_VER regex demands three components (`x.y.z`) and
    // rejects our two-component `0.18`, throwing HeaderParseException at :patchPluginXml. Widen it
    // to accept any dotted numeric version (`0.18`, `0.18.0`, `1.2.3`); the capture group feeds the
    // version key. Requiring at least one dot avoids matching stray integers (years, issue numbers)
    // that appear elsewhere in a header.
    headerParserRegex.set("""(\d+(?:\.\d+)+)""")
}

tasks {

    wrapper {
        gradleVersion = providers.gradleProperty("gradleVersion").get()
    }

    register<JavaExec>("ktlintCheck") {
        group = "verification"
        description = "Check Kotlin code style with ktlint"
        classpath = ktlintConfig
        mainClass.set("com.pinterest.ktlint.Main")
        // ktlint discovers .editorconfig from each file's directory upward.
        args("src/**/*.kt")
        // ktlint 1.x performs reflective access that JDK 17+ blocks by default.
        jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
    }

    register<JavaExec>("ktlintFormat") {
        group = "formatting"
        description = "Format Kotlin code with ktlint"
        classpath = ktlintConfig
        mainClass.set("com.pinterest.ktlint.Main")
        args("-F", "src/**/*.kt")
        jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
    }

    register<Exec>("lintDocs") {
        group = "verification"
        description = "Validate documentation front-matter against the manage-docs standard"
        workingDir = rootDir
        commandLine("python3", "scripts/lint_docs.py", "docs")
    }

    named("check") {
        dependsOn("lintDocs")
    }

    verifyPlugin {
        val reportsDir = verificationReportsDirectory
        val allowlist = layout.projectDirectory.file("gradle/verifier-internal-api-allowlist.txt")
        val pluginDirName = "net.internetisalie.lunar/${project.version}"
        val verifiedIdes = ides
        doLast {
            val ideDirs = reportsDir.get().asFile.listFiles().orEmpty().filter { it.isDirectory }
            val reportFiles = ideDirs.map { it.resolve("plugins/$pluginDirName") }
            val expectedIdeCount = verifiedIdes.files.size
            check(ideDirs.size == expectedIdeCount && reportFiles.all { it.resolve("verification-verdict.txt").isFile }) {
                "No verifier verdict under ${reportsDir.get().asFile}/<IDE>/plugins/$pluginDirName for each of " +
                    "$expectedIdeCount verified IDEs; found ${ideDirs.map { it.name }}"
            }
            val reported =
                reportFiles
                    .map { it.resolve("internal-api-usages.txt") }
                    .filter { it.isFile }
                    .flatMap { it.readLines() }
                    .filter { it.isNotBlank() }
                    .map { it.substringBefore(". This method") }
                    .toSortedSet()
            val allowed =
                allowlist.asFile
                    .readLines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toSortedSet()
            val unexpected = reported - allowed
            val stale = allowed - reported
            if (unexpected.isNotEmpty() || stale.isNotEmpty()) {
                throw GradleException(
                    "Internal API usages differ from ${allowlist.asFile.name}.\n" +
                        "Not allowlisted:\n" + unexpected.joinToString("\n") +
                        "\nAllowlisted but no longer reported:\n" + stale.joinToString("\n"),
                )
            }
        }
    }

    publishPlugin {
        dependsOn(patchChangelog)
    }

    // Every PrepareSandboxTask, not only the default one: each runIde registration (and runIde itself)
    // prepares its own `plugins_<task>` sandbox through a `prepareSandbox_<task>` task (BUG-536).
    // The unit-test sandboxes (`prepareTest*Sandbox`) are left out: unit tests do not read the assets.
    withType<PrepareSandboxTask>().matching { !it.name.startsWith("prepareTest") }.configureEach {
        from(layout.projectDirectory.dir("src/main/resources/platform")) {
            into(pluginName.map { "$it/platform" })
        }
        from(layout.projectDirectory.dir("src/main/resources/runtime")) {
            into(pluginName.map { "$it/runtime" })
        }
        // Debugger runtime scripts (debug.lua / mobdebug / lunar.debug) are copied to the plugin
        // root so LuaFileUtil.getPluginVirtualDirectoryChild("lua") finds them at runtime. The
        // LuaRocks bridge scripts (rockspec.lua / lunar.json / lunar.export) instead ship as
        // classpath resources under src/main/resources/lua and are extracted by LuaRocksBridgeFiles.
        from(layout.projectDirectory.dir("src/main/lua")) {
            into(pluginName.map { "$it/lua"})
        }
        // Ship the license and third-party attribution files at the plugin root so the
        // distributed zip carries them — required by Apache-2.0 §4(a)/(d) (bundle the
        // License + NOTICE with every distribution). See THIRD-PARTY.md for the registry.
        from(layout.projectDirectory.file("LICENSE")) {
            into(pluginName)
        }
        from(layout.projectDirectory.file("NOTICE")) {
            into(pluginName)
        }
        from(layout.projectDirectory.file("THIRD-PARTY.md")) {
            into(pluginName)
        }
    }

    test {
        useJUnitPlatform()
        dependsOn(prepareSandbox)
        systemProperty("sandbox.home", prepareSandbox.get().sandboxDirectory.get().asFile.absolutePath)
        systemProperty("plugin.name", providers.gradleProperty("pluginName").get())
        // BUG-539: the plugin's own resources (the JSON schemas) load from its jar in the test sandbox,
        // which is not a root tests may read. Whichever test loads them first failed on CI, where
        // the checkout is not under $HOME, so the failure moved with test order.
        val testPluginDir = project.tasks.named<PrepareSandboxTask>("prepareTestSandbox").get().pluginDirectory
        systemProperty("vfs.additional-allowed-roots", testPluginDir.get().asFile.absolutePath)
        // BUG-536: the asset copy must reach the per-task sandboxes `runIde` launches from, not only
        // the default one. `prepareSandbox_runIde` shares the test platform, so it costs no download.
        val assetSandboxes = listOf(prepareSandbox, project.tasks.named<PrepareSandboxTask>("prepareSandbox_runIde"))
        dependsOn(assetSandboxes)
        systemProperty(
            "lunar.sandbox.pluginDirs",
            assetSandboxes.joinToString(File.pathSeparator) { it.get().pluginDirectory.get().asFile.absolutePath },
        )
        // MAINT-38 tier 1 — Java Flight Recorder on demand: `./gradlew test -PjfrProfile`, or
        // `-PjfrProfile=default` for the low-overhead event set. OFF unless asked for, so the
        // routine loop starts no recording and carries no sampling cost.
        //
        // The gate is read once, here, and republished to the forked JVM as a system property so
        // `JfrRecordingFlagTest` can assert that a recording is running exactly when the build was
        // asked for one. The property is set UNCONDITIONALLY and the JVM arg conditionally, which is
        // what makes that assertion able to fail: hoisting the `jvmArgs` call out of the `if` turns
        // the default run red instead of silently taxing every future test run.
        val jfrRequested = project.hasProperty("jfrProfile")
        systemProperty("lunar.jfr.requested", jfrRequested.toString())
        if (jfrRequested) {
            val jfrRecordingDir = layout.buildDirectory.dir("jfr").get().asFile
            doFirst { jfrRecordingDir.mkdirs() }
            val jfrSettings = (project.property("jfrProfile") as? String)?.takeIf { it.isNotBlank() } ?: "profile"
            // `filename=` pointing at a DIRECTORY makes the JVM mint one uniquely named file per
            // fork (`hotspot-pid-<pid>-id-<n>-<timestamp>.jfr`), so forks never overwrite each
            // other. A deep `stackdepth` is not optional here: the PSI/type-engine stacks this
            // exists to attribute are far past JFR's 64-frame default, and a truncated stack loses
            // precisely the caller frames that separate a cache miss from an inner hot loop.
            jvmArgs(
                "-XX:StartFlightRecording=name=lunar-test,settings=$jfrSettings," +
                    "filename=${jfrRecordingDir.absolutePath},dumponexit=true",
                "-XX:FlightRecorderOptions=stackdepth=1024",
                "-XX:+UnlockDiagnosticVMOptions",
                "-XX:+DebugNonSafepoints",
            )
        }
        // Performance/benchmark suites are excluded from the routine loop to keep it fast. Run the
        // whole suite including them on demand with `./gradlew test -PwithPerf`. (NB: the perf
        // suites currently have a warmup/isolation dependency and only pass as part of the full
        // run, not when filtered to run alone — tracked as a separate perf-test cleanup. They reuse
        // the IntelliJ-configured `test` task; a standalone Test task fails at platform fixture init.)
        if (!project.hasProperty("withPerf")) {
            filter {
                excludeTestsMatching("*Performance*")
                excludeTestsMatching("*Benchmark*")
                isFailOnNoMatchingTests = false
            }
        }
        // BUG-446: tests that drive real Docker — they need a running daemon and pull images, so
        // they are opt-in the way the corpus sweeps below are: `./gradlew test -PwithDocker`. They
        // live in `src/test` rather than the `redisIntegrationTest` source set because they are
        // BasePlatformTestCase — they hand a real Project to LuaRedisServerLauncher — and only this
        // IJPGP-configured task supplies the platform JVM setup that needs (`--add-opens`,
        // `idea.home.path`, and a class loader that must be set at fork time). A hand-registered
        // Test task supplies none of it, which is the same limitation the note above records.
        if (!project.hasProperty("withDocker")) {
            filter {
                excludeTestsMatching("*DockerTest")
                isFailOnNoMatchingTests = false
            }
        }
        // MAINT-54: the type-checking false-negative audit edits and re-analyses copies of every
        // corpus member's declared-demand sites. Its own opt-in, never -PwithCorpus (BUG-418: it
        // would share the sweeps' JVM and shift their baselines):
        // `./gradlew test -PwithTypeAudit --tests '*FalseNegativeAudit*'`.
        if (!project.hasProperty("withTypeAudit")) {
            filter {
                excludeTestsMatching("*FalseNegativeAudit*")
                isFailOnNoMatchingTests = false
            }
        } else {
            val typeAuditDir = layout.buildDirectory.dir("type-audit").get().asFile
            doFirst { typeAuditDir.deleteRecursively() }
        }
        // MAINT-56: MAINT-54's audit over the representative type corpus (tooling/corpus/type-corpus.json).
        // Its own opt-in, never with -PwithCorpus or -PwithTypeAudit (BUG-418):
        // `./gradlew test -PwithTypeCorpus --tests '*RepresentativeTypeAudit*'`.
        if (!project.hasProperty("withTypeCorpus")) {
            filter {
                excludeTestsMatching("*RepresentativeTypeAudit*")
                isFailOnNoMatchingTests = false
            }
        } else {
            val typeCorpusDir = layout.buildDirectory.dir("type-corpus").get().asFile
            doFirst { typeCorpusDir.deleteRecursively() }
        }
        // MAINT-60: per-file snapshot cost over the type corpus. Its own opt-in (BUG-418):
        // `./gradlew test -PwithSnapshotSweep --tests '*SnapshotCostSweep*'`.
        if (!project.hasProperty("withSnapshotSweep")) {
            filter {
                excludeTestsMatching("*SnapshotCostSweep*")
                isFailOnNoMatchingTests = false
            }
        } else {
            val snapshotCostDir = layout.buildDirectory.dir("snapshot-cost").get().asFile
            doFirst { snapshotCostDir.deleteRecursively() }
            // MAINT-63: the after-edit oracle runs apart from timing sweeps: `-PwithSnapshotOracle`.
            systemProperty("lunar.snapshotCost.oracle", project.hasProperty("withSnapshotOracle").toString())
            // MAINT-61: the pair-scan differential over a sweep: `-PwithPairScanDifferential`.
            systemProperty("lunar.pairScan.differential", project.hasProperty("withPairScanDifferential").toString())
            // TYPE-25-05 Phase 5: the sweep under the linked engine (`-PlinkedEngine`), and without member source
            // locations (`-PlinkedNoSources`, DR-19).
            systemProperty("lunar.snapshotCost.linkedEngine", project.hasProperty("linkedEngine").toString())
            systemProperty("lunar.snapshotCost.noSources", project.hasProperty("linkedNoSources").toString())
        }
        // TYPE-25-02: the linker's export sweep over the type corpus. Its own opt-in (BUG-418):
        // `./gradlew test -PwithLinkSweep --tests '*LinkExportSweep*'`.
        if (!project.hasProperty("withLinkSweep")) {
            filter {
                excludeTestsMatching("*LinkExportSweep*")
                isFailOnNoMatchingTests = false
            }
        } else {
            val linkSweepDir = layout.buildDirectory.dir("link-sweep").get().asFile
            doFirst { linkSweepDir.deleteRecursively() }
        }
        // TYPE-25-06 Phase 2: the parity gate's findings detail. Its own opt-in (BUG-418):
        // `./gradlew test -PwithLinkParity -PlinkParityDiffers=<file> --tests '*LinkParityFindings*'`, <file> holding
        // `digest_agreement.py`'s `differs <member> <file>` lines.
        if (!project.hasProperty("withLinkParity")) {
            filter {
                excludeTestsMatching("*LinkParityFindings*")
                isFailOnNoMatchingTests = false
            }
        } else {
            val linkParityDir = layout.buildDirectory.dir("link-parity").get().asFile
            doFirst { linkParityDir.deleteRecursively() }
            systemProperty("lunar.linkParity.differs", project.findProperty("linkParityDiffers")?.toString() ?: "")
        }
        // TYPE-25-04 Phase 5: the relink sweep over the type corpus. Its own opt-in (BUG-418):
        // `./gradlew test -PwithRelinkSweep [-PnoSettle] --tests '*RelinkSweep*'`.
        if (!project.hasProperty("withRelinkSweep")) {
            filter {
                excludeTestsMatching("*RelinkSweep*")
                isFailOnNoMatchingTests = false
            }
        } else {
            val relinkSweepDir = layout.buildDirectory.dir("relink-sweep").get().asFile
            doFirst { relinkSweepDir.deleteRecursively() }
        }
        // TYPE-25-04 Gate 1: the cold path's timing gate over the link sweep's query rows. Opt-in:
        // `./gradlew test -PcoldGateDir=<dir> --tests '*ColdGate*'`, <dir> holding session/run*.jsonl and service/run*.jsonl.
        if (!project.hasProperty("coldGateDir")) {
            filter {
                excludeTestsMatching("*ColdGate*")
                isFailOnNoMatchingTests = false
            }
        } else {
            systemProperty("lunar.coldGate.dir", project.findProperty("coldGateDir")?.toString() ?: "")
        }
        // TYPE-25-04 Phase 4: the relink fuzzer's long run. Opt-in:
        // `./gradlew test -PrelinkFuzzRuns=<n> [-PrelinkFuzzSeed=<first>] [-PrelinkFuzzGeneric|-PrelinkFuzzStructure] --tests '*RelinkFuzz*'`.
        if (project.hasProperty("relinkFuzzRuns")) {
            systemProperty("lunar.relinkFuzz.runs", project.property("relinkFuzzRuns").toString())
            systemProperty("lunar.relinkFuzz.seed", (project.findProperty("relinkFuzzSeed") ?: "1").toString())
            systemProperty("lunar.relinkFuzz.generic", project.hasProperty("relinkFuzzGeneric").toString())
            systemProperty("lunar.relinkFuzz.structure", project.hasProperty("relinkFuzzStructure").toString())
        }
        // TYPE-25-04: the fuzzer and the relink sweep with every service built with no settle: `-PnoSettle`.
        if (project.hasProperty("noSettle")) {
            systemProperty("lunar.link.noSettle", "true")
        }
        // TYPE-25-05: every test JVM with the linked type engine on: `-PlinkedEngine` (DR-15).
        if (project.hasProperty("linkedEngine")) {
            systemProperty("lunar.types.linkedEngine", "true")
            // The property pins the switch on: setValue(false) drops back to it (RegistryValue.kt:278-279).
            filter {
                excludeTestsMatching("*LuaLinkedSnapshotTest.testFlip*")
                excludeTestsMatching("*LuaLinkedDoorsTest.testDeclaredSignatureParity")
            }
        }
        // MAINT-65: alone-read findings digests (MAINT-65-02). Opt-in:
        // `./gradlew test -PwithAloneDigest -PaloneDigestBase=<sweep.jsonl> -PaloneDigestChange=<sweep.jsonl> --tests '*LuaAloneDigestTest*'`.
        if (!project.hasProperty("withAloneDigest")) {
            filter {
                excludeTestsMatching("*AloneDigest*")
                isFailOnNoMatchingTests = false
            }
        } else {
            systemProperty("lunar.aloneDigest.baseSweep", project.findProperty("aloneDigestBase")?.toString() ?: "")
            systemProperty("lunar.aloneDigest.changeSweep", project.findProperty("aloneDigestChange")?.toString() ?: "")
        }
        // MAINT-40: the findings directory holds exactly one invocation's files, which is what lets
        // tooling/corpus/corpus_ctrf.py read the run's shape from it.
        if (project.hasProperty("withCorpus")) {
            val corpusFindingsDir = layout.buildDirectory.dir("corpus-findings").get().asFile
            doFirst { corpusFindingsDir.deleteRecursively() }
        }
        // MAINT-45: counted workloads get a JVM of their own (design §5, DR-02), so they run only when asked.
        if (project.hasProperty("withPerfRecords")) {
            val perfRecordsDir = layout.buildDirectory.dir("perf-records").get().asFile
            doFirst { perfRecordsDir.deleteRecursively() }
        } else {
            filter {
                excludeTestsMatching("*PerfRecord*")
                isFailOnNoMatchingTests = false
            }
        }
        // Corpus sweeps index whole pinned third-party projects (~300 files) and are far slower
        // than the routine loop, so they are opt-in: `./gradlew test -PwithCorpus`. They also need
        // the corpus fetched (tooling/corpus/fetch-corpus.py) into the out-of-repo test/ tree,
        // which a CI checkout does not have.
        if (!project.hasProperty("withCorpus")) {
            filter {
                // Matches test METHOD names as well as class names (BUG-497), so only the sweep
                // classes may contain `Corpus` anywhere; SweepNamingGuardTest enforces it.
                excludeTestsMatching("*Corpus*")
                // Opt-in with the sweeps (it indexes the same corpus) but deliberately NOT named
                // `*Corpus*` (class or method): the ratchet's contract is that recording and verification share the
                // invocation shape (BUG-418), and anything inside the `--tests '*Corpus*'` filter
                // shares the sweeps' JVM and shifts their counts. Measured: including it moved
                // luacheck's LuaTypeAssignability by +12. Run it by name.
                excludeTestsMatching("*InspectionParityTest")
                // BUG-473 DR-6: the sized annotated fixture whose root-resolution budget a
                // whole-project sweep cannot gate. Same opt-in and the same naming rule as the
                // line above (class and method names alike): it belongs in the corpus lane but
                // must stay outside the `--tests '*Corpus*'` shape the sweeps' baselines were recorded in.
                excludeTestsMatching("*AnnotatedFixtureSweepTest")
                isFailOnNoMatchingTests = false
            }
        }
        // MAINT-48: the patterns this invocation actually filtered on, for tooling/ctrf/junit_ctrf.py.
        // Outside test-results/test/, whose contents the task's report replaces (MAINT-48 DR-02).
        val testFilterFile = layout.buildDirectory.file("test-results/test-filter.json").get().asFile
        outputs.file(testFilterFile)
        doFirst {
            val effectiveFilter = (this as Test).filter
            val commandLinePatterns = (effectiveFilter as? DefaultTestFilter)?.commandLineIncludePatterns.orEmpty()
            testFilterFile.parentFile.mkdirs()
            testFilterFile.writeText(
                JsonOutput.toJson(
                    mapOf(
                        "schema" to 1,
                        "excludePatterns" to effectiveFilter.excludePatterns.sorted(),
                        "includePatterns" to effectiveFilter.includePatterns.sorted(),
                        "commandLineIncludePatterns" to commandLinePatterns.sorted(),
                    ),
                ) + "\n",
            )
        }
        // Rewrite the recorded baselines instead of gating on them, for when a sweep legitimately
        // moves (corpus re-pinned, or the plugin got better).
        if (project.hasProperty("recordCorpusBaseline")) {
            systemProperty("lunar.corpus.record", "true")
        }
        // MAINT-37: one arm of a member-alone attribution pair (`bare` or `pinned`). Writes a tally
        // under build/corpus-attribution/ instead of gating; never combined with recordCorpusBaseline.
        if (project.hasProperty("corpusAttribution")) {
            systemProperty("lunar.corpus.attribution", project.property("corpusAttribution").toString())
        }
        // TYPE-12: record the type goldens from the current engine into build/type-golden/recorded/
        // instead of gating on them; the recording is copied back into src/test/resources by hand.
        if (project.hasProperty("recordTypeGolden")) {
            systemProperty("lunar.typegolden.record", "true")
        }
        // MAINT-55: record the LuaCATS conformance results into build/conformance/recorded/ instead of
        // ratcheting on them; the recording is copied back into src/test/resources by hand.
        if (project.hasProperty("recordConformance")) {
            systemProperty("lunar.conformance.record", "true")
        }
    }

    val integrationTest by intellijPlatformTesting.testIdeUi.registering {
        task {
            val integrationTestSourceSet = sourceSets.getByName("integrationTest")
            testClassesDirs = integrationTestSourceSet.output.classesDirs
            classpath = integrationTestSourceSet.runtimeClasspath
            useJUnitPlatform()
            dependsOn(prepareSandbox)
            systemProperty("path.to.build.plugin", layout.buildDirectory.dir("distributions").map { it.asFile.resolve("lunar-${providers.gradleProperty("pluginVersion").get()}.zip").absolutePath }.get())
        }
    }

    // Redis Docker integration tests — not part of `test` (RISK-R10 / design §7), but `build` runs them:
    // `check` depends on `koverVerify`, and Kover depends on every Test task.
    // Fails loudly (not skip) when Docker is unavailable — see RedisIntegrationTest.assertDockerAvailable().
    register<Test>("redisIntegrationTest") {
        group = "verification"
        description = "Run Redis/Valkey Docker integration tests (requires Docker on PATH)"
        val redisIntegrationTestSourceSet = sourceSets.getByName("redisIntegrationTest")
        testClassesDirs = redisIntegrationTestSourceSet.output.classesDirs
        classpath = redisIntegrationTestSourceSet.runtimeClasspath
        useJUnit()
    }
}
