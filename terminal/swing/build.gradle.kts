plugins {
    id("ghostty.java")
    id("ghostty.publishing")
}

description = "Swing terminal component"

dependencies { api(projects.ghosttyTerminal) }
tasks.test { systemProperty("java.awt.headless", "true") }
