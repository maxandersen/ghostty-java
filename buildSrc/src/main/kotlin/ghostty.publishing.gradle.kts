plugins {
    `java-library`
    `maven-publish`
}

java {
    withSourcesJar()
    withJavadocJar()
}

tasks.javadoc {
    options.encoding = "UTF-8"
    (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:none", true)
}

publishing {
    publications.create<MavenPublication>("mavenJava") {
        from(components["java"])
        pom {
            name = project.name
            description = provider { project.description ?: project.name }
            url = "https://github.com/maxandersen/ghostty-java"
            licenses { license { name = "MIT"; url = "https://spdx.org/licenses/MIT.html" } }
        }
    }
    if (project.name != "ghostty-vt-natives") repositories.maven {
        name = "staging"
        url = rootProject.layout.buildDirectory.dir("staging-snapshots").get().asFile.toURI()
    }
}
