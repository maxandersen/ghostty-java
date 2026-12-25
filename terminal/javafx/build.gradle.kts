plugins {
    id("ghostty.java")
    id("ghostty.publishing")
    alias(libs.plugins.javafx)
}

description = "JavaFX terminal view"

javafx {
    version = libs.versions.javafx.get()
    modules("javafx.graphics")
    configuration = "api"
}

dependencies { api(projects.ghosttyTerminal) }
tasks.test {
    systemProperty("java.awt.headless", "true")
    systemProperty("glass.platform", "Headless")
    systemProperty("prism.order", "sw")
}
