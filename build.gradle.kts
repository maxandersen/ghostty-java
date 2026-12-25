import dk.xam.ghostty.vt.ffm.GhosttyPlatform

plugins {
    alias(libs.plugins.komple)
    alias(libs.plugins.zig)
    alias(libs.plugins.jextract)
}

allprojects {
    group = "dk.xam.ghostty"
    version = "0.1.0-SNAPSHOT"
    repositories { mavenCentral() }
}

val pins = file("third_party/ghostty.properties").properties()
val host = GhosttyPlatform.current()
val zigHost = host.arch() + "-" + if (host.os() == "osx") "macos" else host.os()
val zigArchive = file(".komple/downloads/zig/" + pins.getProperty("zig.url.$zigHost", "").substringAfterLast('/'))

komple {
    zig {
        version = pins.getProperty("zig.version")
        publicKey = pins.getProperty("zig.minisign.pubkey")
    }
    jextract {
        val pin = pins.getProperty("jextract.version")
        version = pin.substringAfter('+')
        jdkVersion = JavaVersion.toVersion(pin.substringBefore('+'))
        checksums {
            linuxAarch64 = pins.getProperty("jextract.sha256.linux-aarch64")
            linuxX64 = pins.getProperty("jextract.sha256.linux-x64")
            macosAarch64 = pins.getProperty("jextract.sha256.macos-aarch64")
            macosX64 = pins.getProperty("jextract.sha256.macos-x64")
            windowsX64 = pins.getProperty("jextract.sha256.windows-x64")
        }
    }
}

// Komple verifies Minisign; also enforce our exact pinned archive before extraction.
tasks.matching { it.name == "zigExtract" }.configureEach {
    val expected = pins.getProperty("zig.sha256.$zigHost")
    inputs.property("pinnedSha256", expected)
    doFirst { zigArchive.verifySha256(expected) }
}

// These tasks use their own HTTP clients, outside Gradle's offline resolver.
tasks.matching { it.name in listOf("zigDownload", "jextractDownload") }.configureEach {
    onlyIf("tool downloads enabled") { !gradle.startParameter.isOffline }
}
