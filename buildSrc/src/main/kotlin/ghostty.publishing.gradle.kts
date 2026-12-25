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
    // Never publish a host-only JAR under the universal coordinates.
    if (providers.gradleProperty("allNatives").isPresent && project.version.toString().endsWith("-SNAPSHOT")) {
        repositories.maven {
            name = "centralSnapshots"
            url = uri("https://central.sonatype.com/repository/maven-snapshots/")
            credentials(PasswordCredentials::class)
        }
    }
    repositories.maven {
        name = "staging"
        url = rootProject.layout.buildDirectory.dir("staging-deploy").get().asFile.toURI()
    }
}
