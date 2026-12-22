<div align="center">

# LiteMC

**A Java library for Minecraft: Java Edition launchers.** Installs vanilla and modded clients into isolated game directories and launches them with a nickname or a Microsoft (Xbox) account.

<p align="center">
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/badge/Java-17%2B-007396?logo=java&logoColor=white&style=for-the-badge" alt="Java 17+"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-4caf50?style=for-the-badge" alt="Apache 2.0 License"></a>
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/badge/GitHub-kotykua%2Flitemc-24292f?logo=github&logoColor=white&style=for-the-badge" alt="GitHub Repository"></a>
  <a href="https://www.linux.org/"><img src="https://img.shields.io/badge/Best_Works%C2%A9_On-Linux-blue?style=for-the-badge" alt="Best Works© On Linux"></a>
</p>

<p align="center">

  [Features](#features) • [Installation](#installation) • [Quick Start](#quick-start) • [Usage](#usage) • [API Overview](#api-overview) • [Building](#building) • [License](#license)

</p>


</div>

<div align="center">
  <img src="https://repobeats.axiom.co/api/embed/95bc0df32911aa92932809ef5d6d09cc0f36850f.svg" alt="Repobeats analytics image">
</div>

LiteMC is a small Java library with minimal dependencies for Minecraft: Java Edition launchers. It installs vanilla and modded clients into isolated game directories and launches them with an offline nickname or a Microsoft (Xbox/MSA) account — no bundled launcher executable, just a library for your launcher.

## Features

- 📦 **Vanilla clients** — install Minecraft Java Edition versions from Mojang's version manifest (release, snapshot, old_beta, old_alpha) with SHA-1 verification of downloads.
- 🔌 **Mod loaders** — Forge, NeoForge, Fabric, Quilt, and LiteLoader via their official metadata APIs and installers.
- 🌫️ **OptiFine** — build discovery via BMCLAPI with server-provided SHA-1 verification and installer JAR validation; local installer JARs are supported.
- 🧩 **Modrinth content** — install mods, resource packs, data packs, shaders, and modpacks into the corresponding folders of the game directory.
- ☕ **JDK installation** — download Eclipse Temurin JDKs from the Adoptium API for the current platform (`installJdk()`, `installJdkFor(version)`).
- 🔐 **Microsoft accounts** — interactive MSA/Xbox sign-in in the browser (OAuth 2.0 + PKCE), token exchange via Xbox Live/XSTS, persisted JSON accounts with token refresh.
- 🎮 **Client launch** — launch with an offline nickname (1–16 printable ASCII characters, no spaces) or an online Microsoft account; `LaunchOptions` controls heap size, window resolution, and extra JVM arguments. The selected Java executable must be at least the major version required by the game version.
- ⚙️ **Reliable downloads** — parallel downloads, MD5/SHA-1/SHA-256 checksum and file-size verification, atomic file moves, retries, and HTTPS-only redirect chains.

## Installation

LiteMC is published to Maven Central. Coordinates from `build.gradle.kts`: group `io.github.kotykua`, artifact `litemc` (the version is taken from the `releaseVersion` Gradle property). Published artifact: <https://central.sonatype.com/artifact/io.github.kotykua/litemc>.

<details>
<summary>Gradle (Kotlin DSL)</summary>

`settings.gradle.kts`:

```kotlin
includeBuild("../litemc")
```

`build.gradle.kts`:

```kotlin
dependencies {
    implementation("io.github.kotykua:litemc:1.0-SNAPSHOT")
}
```

</details>

<details>
<summary>Gradle (Groovy)</summary>

`settings.gradle`:

```groovy
includeBuild("../litemc")
```

`build.gradle`:

```groovy
dependencies {
    implementation 'io.github.kotykua:litemc:1.0-SNAPSHOT'
}
```

</details>

<details>
<summary>Maven</summary>

First, install the built JAR into your local repository:

```bash
mvn install:install-file -Dfile=litemc-1.0-SNAPSHOT.jar -DgroupId=io.github.kotykua \
    -DartifactId=litemc -Dversion=1.0-SNAPSHOT -Dpackaging=jar
```

Then add:

```xml
<dependency>
    <groupId>io.github.kotykua</groupId>
    <artifactId>litemc</artifactId>
    <version>1.0-SNAPSHOT</version>
</dependency>
```

</details>

## Quick Start

```java
import io.github.kotykua.litemc.LaunchOptions;
import io.github.kotykua.litemc.MinecraftLauncher;
import io.github.kotykua.litemc.VersionInfo;

import java.nio.file.Path;

public class Main {
    public static void main(String[] args) throws Exception {
        // Shared cache: version metadata, libraries, and downloads are reused across instances.
        var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));

        // Install the Temurin JDK needed to run the game (the first run requires internet access).
        Path jdk = launcher.installJdk();

        // Get the latest release — client files are not downloaded yet.
        VersionInfo version = launcher.versionInfo(launcher.versions().latestRelease());

        // Install the client into its own game directory with per-file progress.
        var installation = launcher.install(version.id(), Path.of("instances", "vanilla"),
                progress -> System.out.printf("%d/%d %s%n",
                        progress.completed(), progress.total(), progress.file()));

        // Launch with an offline nickname (1–16 printable ASCII characters, no spaces).
        var options = new LaunchOptions(Path.of(jdk.toString(), "bin", "java"), 2048);
        Process game = installation.launch(options, "Player");

        // The error stream is merged into the input stream; drain it while the game is running.
        game.getInputStream().transferTo(System.out);
        System.out.println("Exit code: " + game.waitFor());
    }
}
```

## Usage

**Mod loaders** — list versions first, then install:

```java
import io.github.kotykua.litemc.Loader;

// loaderVersions(Loader.FABRIC, "1.20.1") returns a list of available loader builds
var fabric = launcher.install(Loader.FABRIC, "1.20.1", "0.16.14",
        Path.of("instances", "fabric"));
Process game = fabric.launch(options, "MyNickname");
```

**OptiFine** — filter out preview builds and install:

```java
var build = launcher.optiFineVersions("1.20.1").stream()
        .filter(version -> !version.isPreview())
        .findFirst()
        .orElseThrow();
var optifine = launcher.installOptiFine(build, Path.of("instances", "optifine"));
```

**Modrinth content** — installed into `mods/`, `resourcepacks/`, `datapacks/`, `shaderpacks/`, or `modpacks/`:

```java
List<Path> files = launcher.installModrinth("mod", "sodium", "1.20.1",
        Path.of("instances", "sodium"));
```

**Microsoft account** — OAuth sign-in via the browser, then an online launch:

```java
var account = launcher.loginMicrosoft("YOUR_CLIENT_ID", progress -> {
    if (progress.stage() == MicrosoftLoginProgress.Stage.BROWSER_URL) {
        System.out.println(progress.url());
    }
});
Process game = installation.launch(options, account);
```

Accounts are stored in `cache/accounts/microsoft/<uuid>.json` and can be loaded via `MicrosoftAccount.load()` and refreshed via `account.refresh()`.

## API Overview

All classes live in the `io.github.kotykua.litemc` package.

| Class | Purpose |
|---|---|
| `MinecraftLauncher` | Entry point: version catalog, installation, loaders, OptiFine, Modrinth, JDK installation, and Microsoft sign-in |
| `Installation` | A prepared vanilla/modded client in its own game directory — launch offline with a nickname or online with a Microsoft account |
| `LaunchOptions` (+ `LaunchOptions.Resolution`) | Java executable, maximum heap size (MiB), optional window resolution, extra JVM arguments |
| `VersionInfo` | Version ID, type, and required Java major version (`javaMajorVersion()`) |
| `VersionCatalog` | Mojang version catalog: `latestRelease()`, `latestSnapshot()`, `require(id)` |
| `Loader` | Supported loaders: `FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER` |
| `OptiFineVersion` | BMCLAPI build: MC version, type, patch, file name, Forge note; `isPreview()` |
| `ModrinthProject`, `ModrinthVersion`, `ModrinthFile` | Modrinth projects and their version files |
| `MicrosoftAccount`, `MicrosoftLoginProgress` | MSA/Xbox sign-in (OAuth + PKCE), token exchange, save/load/refresh; login stages |
| `InstallProgress` | Per-file installation progress: `completed()`, `total()`, `file()`, `downloaded()` |

Internal classes — `ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `Metadata`, `MavenArtifact`, `JdkCatalog`, `JdkInstaller`, `ModrinthCatalog`, `OptiFineCatalog`, `ThirdPartyInstaller` — handle downloads, manifests, and third-party installers inside the library.

## Building

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew build
```

JDK 17+ is required; Gradle 9.8 runs via the wrapper. Tests run on JUnit 5, JaCoCo reports are written to `build/reports/jacoco`; the built JAR ends up in `build/libs/`.

## License

LiteMC is released under the Apache License 2.0 — see [LICENSE](LICENSE).

<div align="center">
  <p>Maintained with ☕ by <a href="https://github.com/kotykua">kotykua</a></p>
</div>
