plugins {
    id("ghostty.java")
    id("ghostty.publishing")
}

description = "Shared terminal features"

dependencies { api(projects.ghosttyVt) }
