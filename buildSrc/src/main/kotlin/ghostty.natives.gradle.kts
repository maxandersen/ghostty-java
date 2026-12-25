import dk.xam.ghostty.vt.ffm.GhosttyPlatform
import properties
import verifySha256

plugins { id("ghostty.publishing") }

description = "Prebuilt libghostty-vt libraries"

val pins = rootProject.file("third_party/natives.properties").properties()
val release = pins.getProperty("release")
val distribution = release.substringBefore("-build.")
require(Regex("""libghostty-vt-\d+\.\d+\.\d+-build\.\d+""").matches(release)) { "Unexpected native release: $release" }
val nativeRelease = providers.gradleProperty("nativeRelease").isPresent
if (nativeRelease) version = release.removePrefix("libghostty-vt-").replace("-build.", "-")

publishing.publications.named<MavenPublication>("mavenJava") {
    pom {
        developers { developer { id = "maxandersen"; name = "Max Rydahl Andersen" } }
        scm {
            url = "https://github.com/maxandersen/ghostty-java"
            connection = "scm:git:https://github.com/maxandersen/ghostty-java.git"
            developerConnection = "scm:git:ssh://git@github.com/maxandersen/ghostty-java.git"
        }
    }
}

val mirror = rootProject.file(".ghostty-dist/releases")
val platforms = pins.stringPropertyNames().minus("release").sorted()
val target = providers.gradleProperty("targetClassifier").getOrElse(GhosttyPlatform.current().classifier())
val fromSource = providers.gradleProperty("buildNatives").isPresent
val all = nativeRelease || providers.gradleProperty("allNatives").isPresent
require(!all || !fromSource) { "Build one target at a time with -PbuildNatives" }
// Never stage a host-only or locally compiled JAR for Central.
if (all) publishing.repositories.maven {
    name = if (nativeRelease) "nativeStaging" else "staging"
    val directory = if (nativeRelease) "staging-natives" else "staging-snapshots"
    url = rootProject.layout.buildDirectory.dir(directory).get().asFile.toURI()
}
val selected = if (all) platforms else listOf(target)
require(selected.all { it in platforms }) { "Unsupported native target: $target" }

repositories.exclusiveContent {
    forRepository {
        project.repositories.ivy {
            name = "ghosttyReleases"
            url = when {
                providers.gradleProperty("nativeRepository").isPresent ->
                    rootProject.uri(providers.gradleProperty("nativeRepository").get())
                mirror.resolve(release).isDirectory -> mirror.toURI()
                else -> uri("https://github.com/maxandersen/ghostty-java/releases/download")
            }
            patternLayout { artifact("[revision]/$distribution-[classifier].[ext]") }
            metadataSources { artifact() }
        }
    }
    filter { includeModule("dk.xam.ghostty.dist", "natives") }
}

val stage = tasks.register<Sync>("stageNatives") {
    into(layout.buildDirectory.dir("staged"))
    if (fromSource) {
        dependsOn("buildNatives")
        from(layout.buildDirectory.dir("from-source/$target")) { into(target) }
        from(rootProject.file("third_party/libghostty-vt")) { into(target) }
    }
}

for (platform in selected) {
    if (!fromSource) {
        val binary = configurations.detachedConfiguration(
            dependencies.create("dk.xam.ghostty.dist:natives:$release:$platform@zip")
        ).apply { isTransitive = false }
        stage.configure {
            val expected = pins.getProperty(platform)
            inputs.property("sha256.$platform", expected)
            from(binary.elements.map {
                val archive = it.single().asFile
                archive.verifySha256(expected)
                zipTree(archive)
            }) {
                into(platform)
                exclude("include/**")
                eachFile { if (sourcePath.startsWith("lib/")) path = "$platform/$name" }
                includeEmptyDirs = false
            }
        }
    }

    val suffix = platform.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) }
    val classified = tasks.register<Jar>("jar$suffix") {
        archiveClassifier = platform
        from(stage) { include("$platform/**"); into("ghostty-vt-natives") }
    }
    tasks.assemble { dependsOn(classified) }
    publishing.publications.named<MavenPublication>("mavenJava") { artifact(classified) }
}

tasks.withType<Jar>().configureEach {
    manifest.attributes("Automatic-Module-Name" to "dk.xam.ghostty.vt.natives")
}
tasks.processResources {
    from(stage) { into("ghostty-vt-natives") }
}
