plugins {
    id("ghostty.java")
    alias(libs.plugins.javafx)
}

javafx {
    version = libs.versions.javafx.get()
    modules("javafx.graphics")
}

sourceSets.main { java.setSrcDirs(listOf("src/main")) }

dependencies {
    implementation(projects.ghosttySwing)
    implementation(projects.ghosttyJavafx)
    implementation(projects.ghosttyTamboui)
    implementation(projects.ghosttyPty)
    implementation(libs.tamboui.toolkit)
    runtimeOnly(projects.ghosttyVtNatives)
    runtimeOnly(libs.tamboui.jline3)
    runtimeOnly(libs.slf4j.nop)
}

tasks.register<JavaExec>("smoke") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "examples.Smoke"
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
