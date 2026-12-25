# Central Portal snapshots

Snapshots are public. No GitHub account, token or local build is needed to use them.
From the repository root with JBang:

```sh
jbang --fresh run --repos=central-portal-snapshots examples/src/main/examples/Smoke.java
```

For a standalone JBang script add `//REPOS central-portal-snapshots` above the `//DEPS` lines.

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

Gradle stages the seven Java modules (including `ghostty-vt-ffm`) on Linux. Automatic pushes do not stage or upload native JARs. After the platform and ABI checks pass, JReleaser deploys that same staging repository to Central on pushes to `main`.

Until the [first stable native release](native-build.md#native-maven-release), consumers still use `ghostty-vt-natives:0.1.0-SNAPSHOT`. Refresh it when the native pin changes and before [Central’s 90-day snapshot expiry](https://central.sonatype.org/publish/publish-portal-snapshots/). Run **ci → Run workflow** on `main` with only **Publish to Central Portal snapshots including all natives** selected. This adds the combined JAR and all six classifiers to the Java snapshots. No signing key is needed.

Pull requests only publish to a local staging directory.

Enable [SNAPSHOTs](https://central.sonatype.org/publish/publish-portal-snapshots/) for the verified `dk.xam` namespace in Central Portal. Store the generated token's username and password as `MAVEN_CENTRAL_USERNAME` and `MAVEN_CENTRAL_PASSWORD` in GitHub Actions secrets. Only the upload step receives these credentials.

To inspect the same artifacts locally without credentials:

```sh
./gradlew publishAllPublicationsToStagingRepository
```

The repository is under `build/staging-snapshots/`. Start with an empty staging directory. On ordinary pushes CI checks the seven staged POMs and rejects native artifacts before handing them to [JReleaser](../jreleaser.yml). Its `nexus2` deployer uses the Central Portal snapshot endpoint and is active only for `-SNAPSHOT` versions.
