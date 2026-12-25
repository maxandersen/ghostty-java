plugins {
    id("ghostty.java")
    id("ghostty.publishing")
}

description = "Raw libghostty-vt FFM bindings and native library loader"

dependencies { testImplementation(libs.gson) }
tasks.test {
    systemProperty("ghostty.test.natives", rootProject.file("core/natives/build/staged"))
}
