# GitHub Packages snapshots

GitHub requires authentication even for public Maven packages. Add this repository
to your consuming project's POM, under `<repositories>`:

```xml
<repository>
  <id>ghostty-java-github</id>
  <url>https://maven.pkg.github.com/maxandersen/ghostty-java</url>
  <releases><enabled>false</enabled></releases>
  <snapshots><enabled>true</enabled></snapshots>
</repository>
```

Add a matching server under `<servers>` in `~/.m2/settings.xml`. Set
`GITHUB_USERNAME` and `GITHUB_PACKAGES_TOKEN` in your environment. Use a
[classic personal access token](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-apache-maven-registry)
with `read:packages` and access to the package. Keep credentials out of the POM.

```xml
<server>
  <id>ghostty-java-github</id>
  <username>${env.GITHUB_USERNAME}</username>
  <password>${env.GITHUB_PACKAGES_TOKEN}</password>
</server>
```

Use `mvn -U verify` to refresh snapshots. For a view, replace `ghostty-vt` with
`ghostty-javafx`, `ghostty-tamboui` or `ghostty-swing`. Each view pulls in `ghostty-terminal`. Add `ghostty-pty` separately to run a local process. Omit the native classifier to use the combined six-platform
JAR from CI instead of a single-platform JAR.

## Publishing snapshots

Snapshots consume the six [pinned native release archives](native-build.md#native-releases). Leave the native release candidate option unchecked.

In GitHub Actions, choose **ci → Run workflow** on `main` and
enable **Publish Maven snapshots to GitHub Packages**. Ordinary pushes and PRs
never publish. After the test matrix passes, Maven stages the parent, libraries
and six native builds in one deployment. JReleaser publishes only snapshots,
using the job's `GITHUB_TOKEN` with `packages: write`. No personal token, Java release or Maven Central deployment is needed for publishing.
