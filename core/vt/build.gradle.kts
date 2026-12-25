plugins {
    id("ghostty.java")
    id("ghostty.publishing")
}

description = "Headless terminal emulation using libghostty-vt"

dependencies { api(projects.ghosttyVtFfm) }
