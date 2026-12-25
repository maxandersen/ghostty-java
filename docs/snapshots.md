# Central Portal snapshots

Snapshots are public. No GitHub account, token or local build is needed to use them.
From the repository root with JBang:

```sh
jbang --fresh run --repos=https://central.sonatype.com/repository/maven-snapshots/ examples/src/main/examples/Smoke.java
```

For a standalone JBang script add `//REPOS https://central.sonatype.com/repository/maven-snapshots/` above the `//DEPS` lines.

For Maven, add this repository to your POM and use the [dependencies in the README](../README.md#install):

```xml
<repositories>
  <repository>
    <id>central-snapshots</id>
    <url>https://central.sonatype.com/repository/maven-snapshots/</url>
    <releases><enabled>false</enabled></releases>
    <snapshots><enabled>true</enabled></snapshots>
  </repository>
</repositories>
```

For Gradle (Kotlin DSL):

```kotlin
repositories {
    mavenCentral()
    maven("https://central.sonatype.com/repository/maven-snapshots/") {
        mavenContent { snapshotsOnly() }
        content { includeGroup("dk.xam.ghostty") }
    }
}
```

Use `mvn -U` or `./gradlew --refresh-dependencies` to refresh cached snapshots.
Omit the native classifier for a single JAR covering all six platforms.

## Publishing snapshots

After the platform and ABI checks pass, pushes to `main` publish all eight modules with Gradle.
To retry, run **ci → Run workflow** on `main` with **Publish to Central Portal snapshots** selected and native production off.
Pull requests only publish to a local staging directory.

Enable [SNAPSHOTs](https://central.sonatype.org/publish/publish-portal-snapshots/) for the verified `dk.xam` namespace in Central Portal. Store the generated token's username and password as `MAVEN_CENTRAL_USERNAME` and `MAVEN_CENTRAL_PASSWORD` in GitHub Actions secrets. Only the upload step receives these credentials.

To inspect the same artifacts locally without credentials:

```sh
./gradlew -PallNatives publishAllPublicationsToStagingRepository
```

The repository is under `build/staging-deploy/`. The remote repository is configured only with `-PallNatives` and a `-SNAPSHOT` version, so a host-only build cannot replace the universal native JAR.
