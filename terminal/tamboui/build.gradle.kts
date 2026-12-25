plugins {
    id("ghostty.java")
    id("ghostty.publishing")
}

description = "TamboUI terminal widget and Toolkit element"

dependencies {
    api(projects.ghosttyTerminal)
    api(libs.tamboui.tui)
    compileOnly(libs.tamboui.toolkit)
    compileOnly(projects.ghosttyPty)
    testImplementation(libs.tamboui.toolkit)
    testImplementation(projects.ghosttyPty)
}
