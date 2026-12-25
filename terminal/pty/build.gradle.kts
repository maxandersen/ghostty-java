plugins {
    id("ghostty.java")
    id("ghostty.publishing")
}

description = "Local PTY sessions"

dependencies {
    api(projects.ghosttyTerminal)
    implementation(libs.pty4j)
}

// Pty4J's automatic module name comes from its filename, not its manifest.
tasks.compileJava {
    modularity.inferModulePath = false
    doFirst { options.compilerArgs.addAll(listOf("--module-path", classpath.asPath)) }
}

tasks.javadoc {
    modularity.inferModulePath = false
    doFirst { (options as StandardJavadocDocletOptions).modulePath(classpath.files.toList()) }
}
