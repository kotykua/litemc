<div align="center">

# LiteMC

**A Java library for Minecraft: Java Edition launchers.** Install vanilla and modded clients into isolated game directories and launch them with a nickname or a Microsoft (Xbox) account.

<p align="center">
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/badge/Java-17%2B-007396?logo=java&logoColor=white&style=for-the-badge" alt="Java 17+"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-4caf50?style=for-the-badge" alt="Apache License 2.0"></a>
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/badge/GitHub-kotykua%2Flitemc-24292f?logo=github&logoColor=white&style=for-the-badge" alt="GitHub repository"></a>
</p>

<p align="center">

  [Features](#features) • [Installation](#installation) • [Quick Start](#quick-start) • [Usage](#usage) • [API Overview](#api-overview) • [Building](#building) • [License](#license)

</p>


</div>

LiteMC is a small, dependency-light Java library for Minecraft: Java Edition launchers. It installs vanilla and modded clients into isolated game directories and starts them with an offline nickname or a Microsoft (Xbox/MSA) account — no launcher binary bundled, just a library for your launcher.

## Features

- 📦 **Vanilla clients** — Install Minecraft Java Edition versions from Mojang's version manifest (release, snapshot, old_beta, old_alpha) with SHA-1 verified downloads.
- 🔌 **Mod loaders** — Forge, NeoForge, Fabric, Quilt and LiteLoader via their official metadata APIs and installers.
- 🌫️ **OptiFine** — Discover builds via BMCLAPI with server-provided SHA-1 verification and installer JAR validation; local installer JARs supported.
- 🧩 **Modrinth content** — Install mods, resource packs, data packs, shaders and modpacks into the matching folders of a game directory.
- ☕ **JDK installs** — Download Eclipse Temurin JDKs from the Adoptium API for the current platform (`installJdk()`, `installJdkFor(version)`).
- 🔐 **Microsoft accounts** — Interactive MSA/Xbox sign-in in the browser (OAuth 2.0 + PKCE), token exchange through Xbox Live/XSTS, saved JSON accounts with token refresh.
- 🎮 **Client launch** — Launch a client with an offline nickname (1–16 printable ASCII, no spaces) or an online Microsoft account; `LaunchOptions` controls heap, resolution and extra JVM arguments. The chosen Java executable must be at least the major version required by the game version.
- ⚙️ **Robust downloads** — Parallel downloads, MD5/SHA-1/SHA-256 checksum and size verification, atomic file moves, retries and HTTPS-only redirect chains.

## Installation

LiteMC is published to Maven Central. Coordinates from `build.gradle.kts`: group `io.github.kotykua`, artifact `litemc` (version comes from the `releaseVersion` Gradle property). Published artifact: <https://central.sonatype.com/artifact/io.github.kotykua/litemc>.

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

Install the built JAR into your local repository first:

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
        // Shared cache: version metadata, libraries and downloads are reused between instances.
        var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));

        // Install the Temurin JDK required to run the game (first run needs internet).
        Path jdk = launcher.installJdk();

        // Resolve the latest release — no client files are downloaded yet.
        VersionInfo version = launcher.versionInfo(launcher.versions().latestRelease());

        // Install the client into its own game directory with per-file progress.
        var installation = launcher.install(version.id(), Path.of("instances", "vanilla"),
                progress -> System.out.printf("%d/%d %s%n",
                        progress.completed(), progress.total(), progress.file()));

        // Launch with an offline nickname (1–16 printable ASCII, no spaces).
        var options = new LaunchOptions(Path.of(jdk.toString(), "bin", "java"), 2048);
        Process game = installation.launch(options, "Player");

        // Standard error is merged into the input stream; drain it while the game runs.
        game.getInputStream().transferTo(System.out);
        System.out.println("Exit code: " + game.waitFor());
    }
}
```

## Usage

**Mod loaders** — list versions first, then install:

```java
import io.github.kotykua.litemc.Loader;

// loaderVersions(Loader.FABRIC, "1.20.1") lists available loader builds
var fabric = launcher.install(Loader.FABRIC, "1.20.1", "0.16.14",
        Path.of("instances", "fabric"));
Process game = fabric.launch(options, "MyNickname");
```

**OptiFine** — filter previews and install:

```java
var build = launcher.optiFineVersions("1.20.1").stream()
        .filter(version -> !version.isPreview())
        .findFirst()
        .orElseThrow();
var optifine = launcher.installOptiFine(build, Path.of("instances", "optifine"));
```

**Modrinth content** — installs into `mods/`, `resourcepacks/`, `datapacks/`, `shaderpacks/` or `modpacks/`:

```java
List<Path> files = launcher.installModrinth("mod", "sodium", "1.20.1",
        Path.of("instances", "sodium"));
```

**Microsoft account** — browser-based OAuth sign-in, then launch online:

```java
var account = launcher.loginMicrosoft("YOUR_CLIENT_ID", progress -> {
    if (progress.stage() == MicrosoftLoginProgress.Stage.BROWSER_URL) {
        System.out.println(progress.url());
    }
});
Process game = installation.launch(options, account);
```

Accounts are saved under `cache/accounts/microsoft/<uuid>.json`, loadable with `MicrosoftAccount.load()` and refreshable with `account.refresh()`.

## API Overview

All classes live in the `io.github.kotykua.litemc` package.

| Class | Purpose |
|---|---|
| `MinecraftLauncher` | Entry point: version catalog, installs, loaders, OptiFine, Modrinth, JDK installs and Microsoft login |
| `Installation` | A prepared vanilla/modded client in its own game directory — launch offline with a nickname or online with a Microsoft account |
| `LaunchOptions` (+ `LaunchOptions.Resolution`) | Java executable, max heap (MiB), optional window resolution, extra JVM arguments |
| `VersionInfo` | Version id, type and required Java major version (`javaMajorVersion()`) |
| `VersionCatalog` | Mojang version catalog: `latestRelease()`, `latestSnapshot()`, `require(id)` |
| `Loader` | Supported loaders: `FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER` |
| `OptiFineVersion` | BMCLAPI build: MC version, type, patch, filename, forge note; `isPreview()` |
| `ModrinthProject`, `ModrinthVersion`, `ModrinthFile` | Modrinth projects and their version files |
| `MicrosoftAccount`, `MicrosoftLoginProgress` | MSA/Xbox login (OAuth + PKCE), token exchange, save/load/refresh; login stages |
| `InstallProgress` | Per-file install progress: `completed()`, `total()`, `file()`, `downloaded()` |

Internal classes — `ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `Metadata`, `MavenArtifact`, `JdkCatalog`, `JdkInstaller`, `ModrinthCatalog`, `OptiFineCatalog`, `ThirdPartyInstaller` — handle downloads, manifests and third-party installers internally.

## Building

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew build
```

Requires JDK 17+; Gradle 9.8 runs from the wrapper. Tests run on JUnit 5 and JaCoCo reports appear in `build/reports/jacoco`; the built JAR lands in `build/libs/`.

## License

LiteMC is released under the Apache License 2.0 — see [LICENSE](LICENSE).

<div align="center">
  <p>Maintained with ☕ by <a href="https://github.com/kotykua">kotykua</a></p>
</div>
