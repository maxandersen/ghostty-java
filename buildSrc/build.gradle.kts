plugins { `kotlin-dsl` }

// Share host detection with the runtime loader without depending on the FFM build.
sourceSets.main {
    java.srcDir("../core/ffm/src/main/java")
    java.include("dk/xam/ghostty/vt/ffm/GhosttyPlatform.java")
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

dependencies {
    implementation("org.apache.commons:commons-compress:1.28.0")
}
