rootProject.name = "ghostty-java"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

fun module(name: String, path: String) {
    include(name)
    project(":$name").projectDir = file(path)
}

module("ghostty-vt-ffm", "core/ffm")
module("ghostty-vt-natives", "core/natives")
module("ghostty-vt", "core/vt")
module("ghostty-terminal", "terminal/common")
module("ghostty-pty", "terminal/pty")
module("ghostty-swing", "terminal/swing")
module("ghostty-tamboui", "terminal/tamboui")
// OpenJFX rejects Windows ARM64 during configuration, even for core-only tasks.
val windowsArm64 = System.getProperty("os.name").startsWith("Windows") &&
    System.getProperty("os.arch") in setOf("aarch64", "arm64")
if (!windowsArm64) {
    module("ghostty-javafx", "terminal/javafx")
    module("ghostty-vt-examples", "examples")
}
