// ./gradlew :app:lintChanged -PchangedFiles=<list>
//
// Lint for a pull request. Lint visits the source files one after the other on a single core, which
// takes minutes for all of them, and the Android Gradle plugin has no way to name only some. So this
// runs lint's own command line on the model the plugin writes for lintRelease, with the source folders
// swapped for one that holds only the files in the list. Everything else reaches lint as compiled
// classes, so types still resolve. Resources and the manifest are always checked as a whole.
//
// Only UnusedResources needs to see every file. It runs on its own next to the rest, on all sources,
// and only when a search for the names of new resources, and of those that lost a use, comes up empty.
//
// A change can still cause a finding in a file it does not touch. CI runs lintRelease on master for that.

import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

@UntrackedTask(because = "It only reports, and what it reads is tracked by the tasks before it.")
abstract class LintChangedTask : DefaultTask() {
    @get:Internal abstract val changedFiles: RegularFileProperty

    @get:Internal abstract val model: DirectoryProperty

    @get:Internal abstract val appClasses: ConfigurableFileCollection

    @get:Internal abstract val lintClasspath: ConfigurableFileCollection

    @get:Internal abstract val libraryChecks: ConfigurableFileCollection

    @get:Internal abstract val sdk: DirectoryProperty

    @get:Internal abstract val rootFolder: DirectoryProperty

    @get:Internal abstract val moduleFolder: DirectoryProperty

    /** Not below build/: lint skips what lies there as generated code. */
    @get:Internal abstract val workFolder: DirectoryProperty

    @TaskAction
    fun lint() {
        val work = workFolder.get().asFile
        work.deleteRecursively()
        val originals = stageChangedSources(work.resolve("sources"))
        if (originals.isEmpty() && changedFiles.get().asFile.readLines().none { "/res/" in it }) {
            logger.lifecycle("Lint: no source or resource of the app changed.")
            return
        }
        val shardCount = (project.findProperty("lintShards") as String?)?.toInt() ?: 1
        val everything = project.hasProperty("lintEverything")
        val extra = (project.findProperty("lintExtra") as String?)?.split(' ').orEmpty()
        val heap = (project.findProperty("lintHeap") as String?) ?: "3g"
        val folders = if (shardCount == 1) listOf(work.resolve("sources")) else split(work.resolve("sources"), shardCount)
        val started = System.nanoTime()
        val runs = buildList {
            val fast = if (everything) emptyList() else listOf("-XX:TieredStopAtLevel=1", "-XX:ReservedCodeCacheSize=240m")
            folders.forEachIndexed { i, folder ->
                val m = copyModel(work.resolve("changed$i"), sources = folder)
                add(startLint(m, fast + "-Xmx$heap", *(listOf("--disable", "UnusedResources") + extra).toTypedArray()) to m)
            }
            if (everything || mayLeaveResourcesUnused()) {
                val wholeModel = copyModel(work.resolve("whole"), sources = null)
                add(startLint(wholeModel, listOf("-Xmx$heap"), "--check", "UnusedResources") to wholeModel)
            }
        }
        runs.forEach { (p, m) -> p.onExit().thenRun { println("EXPERIMENT ${m.name} exit ${p.exitValue()} after ${(System.nanoTime() - started) / 1_000_000_000}s, log ${m.resolve(LOG).length()} bytes") } }
        val failed = runs.filter { (process, _) -> process.waitFor() != 0 }
        Thread.sleep(300)
        for ((_, model) in failed) {
            val output = model.resolve(LOG).readText()
            logger.error(originals.entries.fold(output) { text, (staged, original) -> text.replace(staged, original) })
        }
        if (failed.isNotEmpty()) throw GradleException("Lint found problems in the changed files; they are listed above.")
    }

    /**
     * Whether a resource the pull request added, or removed a use of, no longer shows up anywhere.
     * Only a text search that decides whether lint has to look, so when in doubt it says yes.
     */
    private fun mayLeaveResourcesUnused(): Boolean {
        val diff = changedFiles.get().asFile.resolveSibling("changed-lines.diff")
        if (!diff.isFile) return true
        val (added, removed) = diff.readLines().filter { it.startsWith('+') || it.startsWith('-') }.partition { it.startsWith('+') }
        val changedResources = changedFiles.get().asFile.readLines().filter { "/res/" in it && "/res/values" !in it }.map { resourceName(File(it)) }
        val suspects = changedResources + added.flatMap(::definitions) + removed.flatMap(::uses)
        if (suspects.isEmpty()) return false

        val resources = folders("resDirectories").flatMap { it.walk().filter(File::isFile) }
        val texts = (resources.filter { it.extension == "xml" } + folders("javaDirectories").flatMap { it.walk().filter(File::isFile) }).map { it.readText() }
        val defined = resources.map(::resourceName) + texts.flatMap(::definitions)
        val used = texts.flatMapTo(HashSet(), ::uses)
        return suspects.toSet().intersect(defined.toSet()).any { it !in used }
    }

    private fun resourceName(file: File) = file.name.substringBefore('.')

    private fun definitions(text: String): List<String> = DEFINITION.findAll(text).map { it.groupValues[1].replace('.', '_') }.toList()

    private fun uses(text: String): List<String> = USE.findAll(text).map { it.groupValues[1].replace('.', '_') }.toList()

    /** Copies the changed files of the release build and returns where each copy came from. */
    private fun stageChangedSources(into: File): Map<String, String> {
        into.mkdirs()
        val sourceFolders = folders("javaDirectories")
        return changedFiles.get().asFile.readLines()
            .map { rootFolder.get().asFile.resolve(it) }
            .filter { it.isFile && it.extension in setOf("kt", "java") }
            .mapNotNull { file ->
                val folder = sourceFolders.firstOrNull { file.startsWith(it) } ?: return@mapNotNull null
                file.copyTo(into.resolve(file.relativeTo(folder)), overwrite = true).path to file.path
            }
            .toMap()
    }

    private fun split(all: File, count: Int): List<File> {
        val sizes = LongArray(count)
        val into = List(count) { all.resolveSibling("sources$it") }
        all.walk().filter(File::isFile).sortedByDescending { it.length() }.toList().forEach { f ->
            val i = sizes.indices.minBy { sizes[it] }
            sizes[i] += f.length()
            f.copyTo(into[i].resolve(f.relativeTo(all)))
        }
        return into
    }

    /** The folders of the release build the model names in [attribute]. */
    private fun folders(attribute: String): List<File> = parse(model.get().file("release.xml").asFile).elements("sourceProvider")
        .flatMap { it.getAttribute(attribute).split(File.pathSeparator) }
        .map { moduleFolder.get().asFile.resolve(it) }

    /** With [sources], lint sees only that folder and gets the whole app as a library. */
    private fun copyModel(into: File, sources: File?): File {
        model.get().asFile.copyRecursively(into)
        if (sources == null) return into
        edit(into.resolve("release.xml")) { document ->
            document.elements("sourceProvider").forEach { it.setAttribute("javaDirectories", sources.path) }
        }
        edit(into.resolve("release-artifact-libraries.xml")) { document ->
            val library = document.createElement("library")
            library.setAttribute("name", APP)
            library.setAttribute("jars", appClasses.asPath)
            library.setAttribute("resolved", APP.substringBefore('@'))
            document.documentElement.appendChild(library)
        }
        edit(into.resolve("release-artifact-dependencies.xml")) { document ->
            for (scope in document.elements("compile") + document.elements("package")) {
                scope.setAttribute("roots", "$APP,${scope.getAttribute("roots")}")
                val dependency = document.createElement("dependency")
                dependency.setAttribute("name", APP)
                dependency.setAttribute("simpleName", APP.substringBeforeLast(':'))
                scope.appendChild(dependency)
            }
        }
        return into
    }

    private fun startLint(model: File, jvmOptions: List<String>, vararg options: String): Process {
        val java = File(System.getProperty("java.home"), "bin/java").path
        // A file, since Windows allows no command line as long as this class path.
        val classpath = model.resolve("classpath.args")
        classpath.writeText("-cp \"${lintClasspath.asPath.replace('\\', '/')}\"")
        return ProcessBuilder(
            listOf(java, "-XX:+UseParallelGC") + jvmOptions + listOf("@${classpath.path}", "com.android.tools.lint.Main") +
                // Relative, since lint would split "C:\…" at the colon.
                listOf("--lint-model", model.relativeTo(rootFolder.get().asFile).path) +
                listOf("--sdk-home", sdk.get().asFile.path, "--cache-dir", model.resolve("cache").path) +
                listOf("--lint-rule-jars", libraryChecks.asPath, "--exitcode", "--text", "stdout") + options,
        ).directory(rootFolder.get().asFile).redirectErrorStream(true).redirectOutput(model.resolve(LOG)).start()
    }

    private fun parse(file: File) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

    private fun edit(file: File, change: (org.w3c.dom.Document) -> Unit) {
        val document = parse(file)
        change(document)
        TransformerFactory.newInstance().newTransformer().transform(DOMSource(document), StreamResult(file))
    }

    private fun org.w3c.dom.Document.elements(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    private companion object {
        const val APP = "chatter:app-classes:1@jar"
        const val LOG = "lint.log"
        val DEFINITION = Regex("""\bname="([^"]+)"""")
        val USE = Regex("""(?:\bR\.[a-z]+\.|@\+?[a-z]+/)([\w.]+)""")
    }
}

// Lint's version is the plugin's with 23 added to the major one.
val lintVersion = the<VersionCatalogsExtension>().named("libs").findVersion("agp").get().requiredVersion.let { agp ->
    "${agp.substringBefore('.').toInt() + 23}.${agp.substringAfter('.')}"
}
val lintTool = configurations.create("changedLintTool") { isCanBeConsumed = false }
dependencies.add(lintTool.name, "com.android.tools.lint:lint-gradle:$lintVersion")

tasks.register<LintChangedTask>("lintChanged") {
    group = "verification"
    description = "Runs lint on the files named in -PchangedFiles and on all resources."
    val intermediates = layout.buildDirectory.dir("intermediates")
    dependsOn("compileReleaseJavaWithJavac", "generateReleaseRFile", "generateReleaseLintReportModel")
    changedFiles.set(rootProject.file(providers.gradleProperty("changedFiles").get()))
    model.set(intermediates.map { it.dir("lint_report_lint_model/release/generateReleaseLintReportModel") })
    appClasses.from(
        intermediates.map { it.dir("built_in_kotlinc/release/compileReleaseKotlin/classes") },
        intermediates.map { it.dir("javac/release/compileReleaseJavaWithJavac/classes") },
        intermediates.map { it.file("compile_r_class_jar/release/generateReleaseRFile/R.jar") },
    )
    lintClasspath.from(lintTool)
    // The checks libraries such as Compose bring along.
    libraryChecks.from(
        provider {
            configurations.getByName("releaseRuntimeClasspath").incoming
                .artifactView { attributes.attribute(Attribute.of("artifactType", String::class.java), "android-lint") }
                .files
        },
    )
    // Set by build.gradle.kts, since a script applied like this one cannot see the plugin's types.
    @Suppress("UNCHECKED_CAST")
    sdk.set(project.extra["androidSdk"] as Provider<Directory>)
    rootFolder.set(rootDir)
    moduleFolder.set(projectDir)
    workFolder.set(rootProject.file(".gradle/lint-changed"))
}
