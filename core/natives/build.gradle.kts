import dk.xam.ghostty.vt.ffm.GhosttyPlatform

plugins {
    id("ghostty.natives")
    alias(libs.plugins.komple)
}

val pinFile = rootProject.file("third_party/ghostty.properties")
val pin = pinFile.properties()
val vt = pin.getProperty("ghostty.vt.version")
val host = GhosttyPlatform.current()
val target = providers.gradleProperty("targetClassifier").getOrElse(host.classifier())
val zigExe = if (host.os() == "windows") "zig.exe" else "zig"
val zig = if (providers.gradleProperty("zigExecutable").isPresent)
    providers.gradleProperty("zigExecutable").map { rootProject.file(it) }
else komple.tools.zig.installDirectory.map { it.file(zigExe).asFile }
val local = providers.gradleProperty("ghosttySource").orNull?.let { rootProject.file(it) }

repositories.exclusiveContent {
    forRepository {
        project.repositories.ivy {
            url = uri(pin.getProperty("ghostty.release.base"))
            patternLayout { artifact("[artifact]-[revision](-[classifier]).[ext]") }
            metadataSources { artifact() }
        }
    }
    filter { includeModule("org.ghostty", "libghostty-vt") }
}

val archives = configurations.detachedConfiguration(
    dependencies.create("org.ghostty:libghostty-vt:$vt@tar.gz"),
    dependencies.create("org.ghostty:libghostty-vt:$vt:deps@tar.gz")
).apply { isTransitive = false }

val unpacked = layout.buildDirectory.dir("upstream").get().asFile
val releaseSource = unpacked.resolve("libghostty-vt-$vt")
val deps = unpacked.resolve("libghostty-vt-$vt-deps")
val unpackGhostty = tasks.register("unpackGhostty") {
    inputs.files(archives, pinFile)
    outputs.dir(unpacked)
    doLast {
        val hashes = listOf("source", "deps").associate { kind ->
            pin.getProperty("ghostty.$kind.file") to pin.getProperty("ghostty.$kind.sha256")
        }
        archives.forEach { it.verifySha256(hashes.getValue(it.name)) }
        unpacked.deleteRecursively()
        archives.forEach { it.unpackTarGz(unpacked) }
        val header = releaseSource.resolve("include/ghostty/vt/version.h")
        check(releaseSource.resolve("LIB_VERSION").readText().trim() == vt && deps.isDirectory)
        check(header.readLines().contains("#define GHOSTTY_VT_VERSION \"$vt\""))
        releaseSource.resolve(".ghostty-vt-java-verified").writeText(hashes.values.joinToString(" "))
    }
}

// Reuse the canonical Unix generators; neither tool is needed for an ordinary build.
for ((taskName, script) in mapOf("checkAbi" to "check-abi.sh", "generateBindings" to "generate-bindings.sh")) {
    tasks.register<Exec>(taskName) {
        group = "verification"
        dependsOn(unpackGhostty)
        if (taskName == "checkAbi") dependsOn("stageNatives")
        val jextract = komple.tools.jextract.installDirectory.map { it.file("bin/jextract").asFile }
        inputs.file(jextract)
        environment("CDPATH", "")
        environment("GHOSTTY_SOURCE_MODE", "tarball")
        environment("GHOSTTY_SRC", releaseSource)
        environment("STAGE_DIR", layout.buildDirectory.dir("staged").get().asFile)
        doFirst { environment("JEXTRACT", jextract.get()) }
        commandLine("bash", rootProject.file("scripts/$script"))
    }
}

tasks.register<Exec>("buildNatives") {
    group = "build"
    description = "Compile libghostty-vt for $target using pinned Zig"
    val platform = GhosttyPlatform(target.substringBefore('-'), target.substringAfter('-'))
    val lib = platform.libraryFileName()
    val src = local ?: releaseSource
    val dest = layout.buildDirectory.dir("from-source/$target").get().asFile
    val prefix = temporaryDir.resolve("out")
    val options = mutableListOf("-Doptimize=ReleaseFast", "-Dstrip=true", "-Dcpu=baseline")
    if (platform.os() == "linux") options += "-Dtarget=${platform.arch()}-linux-gnu.${pin.getProperty("linux.glibc.min")}"
    else if (target != host.classifier()) options += "-Dtarget=${platform.arch()}-" +
        if (platform.os() == "osx") "macos" else "windows-gnu"

    if (local == null) {
        dependsOn(unpackGhostty)
        inputs.files(archives)
        args("build", "--system", deps)
    } else {
        outputs.upToDateWhen { false }
        args("build", "-Demit-lib-vt", "-Demit-xcframework=false")
    }
    inputs.file(zig)
    inputs.file(pinFile)
    inputs.property("options", options)
    outputs.dir(dest)
    workingDir(src)
    args("--prefix", prefix)
    args(options)
    environment("CDPATH", "")
    environment("ZIG_GLOBAL_CACHE_DIR", temporaryDir.resolve("global").absolutePath)
    environment("ZIG_LOCAL_CACHE_DIR", temporaryDir.resolve("local").absolutePath)
    doFirst {
        temporaryDir.deleteRecursively()
        temporaryDir.mkdirs()
        executable(zig.get())
        val actual = providers.exec { commandLine(zig.get(), "version") }.standardOutput.asText.get().trim()
        check(actual == pin.getProperty("zig.version")) { "Unexpected Zig version: $actual" }
    }
    doLast {
        val output = dest.resolve(lib)
        val built = prefix.resolve("lib/$lib").takeIf { it.isFile } ?: prefix.resolve("bin/$lib")
        built.copyTo(output, overwrite = true)
        val hash = output.sha256()
        dest.resolve("$lib.sha256").writeText("$hash  $lib\n")
        val origin = if (local == null) "tarball ${pin.getProperty("ghostty.source.file")} sha256=${pin.getProperty("ghostty.source.sha256")} + ${pin.getProperty("ghostty.deps.file")} sha256=${pin.getProperty("ghostty.deps.sha256")}" else "local checkout"
        dest.resolve("ghostty-vt-native.properties").writeText("""
            classifier=$target
            library=$lib
            sha256=$hash
            ghostty.vt.version=$vt
            ghostty.source=$origin
            ghostty.tag=${if (local == null) pin.getProperty("ghostty.tag") else "local"}
            ghostty.commit=${if (local == null) pin.getProperty("ghostty.commit") else "local"}
            zig.version=${pin.getProperty("zig.version")}
            build.args=${options.joinToString(" ")}
        """.trimIndent() + "\n")
    }
}
