<div align="center">

<img src="assets/logo.svg" alt="LiteMC logo" width="200">

# LiteMC

**A Java library for building Minecraft: Java Edition launchers.**

Install vanilla and modded clients into isolated game directories and launch them
with an offline nickname or a Microsoft (Xbox) account - no bundled launcher
executable, just a small library for *your* launcher.

[![Maven Central](https://img.shields.io/maven-central/v/io.github.kotykua/litemc?style=for-the-badge&logo=apachemaven&logoColor=white&label=Maven%20Central&color=C71A36)](https://central.sonatype.com/artifact/io.github.kotykua/litemc)
[![Javadoc](https://img.shields.io/badge/Javadoc-latest-5272B4?style=for-the-badge&logo=readthedocs&logoColor=white)](https://javadoc.io/doc/io.github.kotykua/litemc)
[![Docs](https://img.shields.io/badge/documentation-latest-2B5797?style=for-the-badge&logo=readthedocs&logoColor=white)](https://litemc-docs.pages.dev/)
![Java 17+](https://img.shields.io/badge/Java-17%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
[![License](https://img.shields.io/badge/License-Apache_2.0-4caf50?style=for-the-badge)](LICENSE)
[![GitHub stars](https://img.shields.io/github/stars/kotykua/litemc?style=for-the-badge&logo=github&color=24292f)](https://github.com/kotykua/litemc)
[![Maintainability](https://sonarcloud.io/api/project_badges/measure?project=kotykua_litemc&metric=sqale_rating)](https://sonarcloud.io/summary/new_code?id=kotykua_litemc)

<p>
  <a href="#-features">Features</a> •
  <a href="#-requirements">Requirements</a> •
  <a href="#-installation">Installation</a> •
  <a href="#-quick-start">Quick Start</a> •
  <a href="#-usage">Usage</a> •
  <a href="#-api-overview">API</a> •
  <a href="#-security--reliability">Security</a> •
  <a href="#-building-from-source">Building</a> •
  <a href="#-license">License</a>
</p>

</div>

---

## ✨ Features

- 📦 **Vanilla clients** - install any version from Mojang's manifest (release, snapshot, old_beta, old_alpha) with SHA-1-verified downloads.
- 🔌 **Mod loaders** - Forge, NeoForge, Fabric, Quilt, and LiteLoader via their official metadata APIs and installers.
- 🌫️ **OptiFine** - build discovery via BMCLAPI with server-checksum verification and installer JAR validation; local installer JARs work too.
- 🧩 **Modrinth content** - mods, resource packs, data packs, shaders, and modpacks installed into the right game-folder automatically.
- 🧩 **CurseForge content** - mods, modpacks, resource packs, shaders, worlds, and data packs installed into the right game-folder automatically.
- ☕ **JDK management** - fetch Eclipse Temurin JDKs from Adoptium, either a specific major version or the one a game version requires.
- 🔐 **Microsoft accounts** - browser sign-in (OAuth 2.0 + PKCE), Xbox Live/XSTS token exchange, persisted accounts with token refresh.
- 🎮 **Client launch** - offline nickname or online account; `LaunchOptions` controls heap size, window resolution, and extra JVM flags.
- ⚙️ **Reliable downloads** - 16 parallel downloads, MD5/SHA-1/SHA-256 + size verification, atomic file replacement, retries, HTTPS-only redirect chains.

## 📋 Requirements

| | |
|---|---|
| **Java** | 17+ (for the library; the game's own Java is handled by `installJdk…()`) |
| **OS** | Windows, macOS, Linux |
| **Dependencies** | [Gson](https://github.com/google/gson) - the only one |
| **Network** | needed on first install; manifests, metadata, and files are cached afterwards |
| **`tar`** | required on Linux/macOS to unpack `.tar.gz` JDK archives |

## 📦 Installation

LiteMC is on [Maven Central](https://central.sonatype.com/artifact/io.github.kotykua/litemc) - no extra repositories needed.

<details open>
<summary><b>Gradle (Kotlin DSL)</b></summary>

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.kotykua:litemc")
}
```
</details>

<details>
<summary><b>Gradle (Groovy)</b></summary>

```groovy
repositories {
    mavenCentral()
}

dependencies {
    implementation 'io.github.kotykua:litemc'
}
```
</details>

<details>
<summary><b>Maven</b></summary>

```xml
<dependency>
    <groupId>io.github.kotykua</groupId>
    <artifactId>litemc</artifactId>
</dependency>
```
</details>

<details>
<summary><b>Local snapshot build</b></summary>

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew publishToMavenLocal
```

Then add `mavenLocal()` to your repositories and depend on `io.github.kotykua:litemc`.
</details>

## 🚀 Quick Start

The library provides a straightforward API for installing and launching Minecraft:

1. Create a `MinecraftLauncher` instance with a cache directory
2. Get version information using the version catalog
3. Install the required JDK for the selected version
4. Install the client into an isolated game directory
5. Configure launch options (heap size, resolution, JVM arguments)
6. Launch with either an offline nickname or Microsoft account

For detailed usage examples, refer to the [Javadoc documentation](https://javadoc.io/doc/io.github.kotykua/litemc) or the [full documentation](https://litemc-docs.pages.dev/).

## 📖 Usage

### 🔌 Mod loaders

LiteMC supports Forge, NeoForge, Fabric, Quilt, and LiteLoader. The library retrieves available builds through official metadata APIs and runs installers headlessly in isolated directories to prevent library conflicts.

### 🌫️ OptiFine

OptiFine builds are discovered via BMCLAPI with server-checksum verification. You can install from the online catalog (filtering out preview/beta/alpha builds if desired) or use locally downloaded installer JARs.

### 🧩 Modrinth content

Browse and install mods, resource packs, data packs, shaders, and modpacks from Modrinth. The library automatically places files in the correct game folders based on content type. Modpack installation (.mrpack files) handles dependency resolution, loader installation, and file deployment.

A local `.mrpack` archive can be installed directly by its path — the full cycle installs the Minecraft client
and the pack's loader dependency (Forge, NeoForge, Fabric, or Quilt) first, then deploys the pack files and
overrides into the same game directory:

```java
Path pack = Path.of("packs/test-pack.mrpack");
ModpackInstallation installed = launcher.installModpack(pack, gameDirectory, progress::add);
```

Optional pack files can be skipped with `launcher.installModpack(pack, gameDirectory, listener, false)`.

Content categories and their target folders:
- `mod` → `mods/`
- `resourcepack` → `resourcepacks/`
- `datapack` → `datapacks/`
- `shader` → `shaderpacks/`
- `modpack` → `modpacks/` (or game directory for .mrpack installation)

### 🧩 CurseForge content

CurseForge integration requires an API key from [console.curseforge.com](https://console.curseforge.com/). Browse and install mods, modpacks, resource packs, shaders, worlds, and data packs. Files are verified by checksums, and incompatible versions are automatically skipped.

Content classes and their target folders:
- `mod` → `mods/`
- `modpack` → `modpacks/`
- `resourcepack` → `resourcepacks/`
- `shader` → `shaderpacks/`
- `world` → `worlds/`
- `datapack` → `datapacks/`

### 🔐 Microsoft accounts

Interactive browser sign-in uses OAuth 2.0 with PKCE for secure authentication. Accounts are persisted with owner-only permissions on POSIX systems. The library handles Xbox Live/XSTS token exchange and provides token refresh functionality for expired access tokens (typically after ~24 hours).

### ☕ JDK management

Automatically fetch and install Eclipse Temurin JDKs from Adoptium. You can request a specific major version or let the library determine the appropriate JDK for a given Minecraft version. JDKs are cached and downloaded only once.

### 🎮 Launch options

Configure the Java executable path, maximum heap size (in MiB), optional window resolution, and additional JVM arguments. The library validates that the selected Java version meets the game's requirements and automatically manages native library extraction with cleanup.

## 🧭 API Overview

All public classes live in `io.github.kotykua.litemc`.

| Class | Purpose |
|---|---|
| `MinecraftLauncher` | Entry point: version catalog, installation, loaders, OptiFine, Modrinth, CurseForge, JDKs, Microsoft sign-in |
| `Installation` | A prepared client in its own game directory - `launch(options, nickname)` or `launch(options, account)` |
| `LaunchOptions` (+ `Resolution`) | Java executable, max heap (MiB), optional resolution, extra JVM arguments |
| `VersionCatalog` | `latestRelease()`, `latestSnapshot()`, `versions()`, `require(id)` |
| `VersionInfo` | Version ID, type, required Java major version |
| `Loader` | `FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER` |
| `OptiFineVersion` | BMCLAPI build descriptor; `isPreview()` |
| `ModrinthProject` / `ModrinthVersion` / `ModrinthFile` | Modrinth projects, versions, and their files |
| `CurseForgeProject` / `CurseForgeFile` | CurseForge projects and their downloadable files |
| `MicrosoftAccount` / `MicrosoftLoginProgress` | Sign-in, `save` / `load` / `refresh`; login stages |
| `InstallProgress` | Per-file progress: `completed()`, `total()`, `file()`, `downloaded()` |

I/O methods throw `IOException` / `InterruptedException`; unknown IDs or invalid arguments fail with `IllegalArgumentException`. Everything else - download plumbing, metadata parsing, third-party installer runners - is package-private.

### 🗂️ Cache layout

```
cache/
├── version-manifest-v2.json      # Mojang version manifest (offline fallback)
├── versions/<id>/                # version JSON + client JAR
├── libraries/                    # shared libraries, Maven layout
├── assets/                       # indexes, objects, virtual assets, log configs
├── natives/                      # per-run native extraction (auto-cleaned)
├── metadata/                     # cached loader catalogs
├── installers/                   # Forge/NeoForge/OptiFine installers, JDK archives
├── loaders/                      # generated Forge/NeoForge/OptiFine profiles
├── modpacks/                     # downloaded modpack files (.mrpack) awaiting deployment
├── jdks/temurin-<version>/       # installed JDKs
└── accounts/microsoft/<uuid>.json
```

## 🔒 Security & Reliability

- **HTTPS-only downloads** - every hop of every redirect chain is re-validated.
- **Checksums everywhere** - MD5 / SHA-1 / SHA-256 plus file size, verified *before* a file is moved into place; Maven artifacts without a checksum require a trusted `.sha1` sidecar.
- **Atomic writes & retries** - temp file → atomic move, transient failures retried with backoff, 16 parallel downloads.
- **Zip-Slip-safe extraction** - natives and JDK archives cannot escape their target directory; metadata paths are validated against traversal.
- **OAuth 2.0 + PKCE (S256)** - random `state`, loopback-only redirect receiver; account files are `0600` on POSIX.
- **Offline-friendly** - cached manifests and loader catalogs are used when the network is unavailable.

## 🛠️ Building from Source

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew build
```

- JDK 17+ required; the Gradle wrapper handles Gradle itself.
- Tests run on JUnit Jupiter; JaCoCo coverage reports go to `build/reports/jacoco`.
- The JAR is written to `build/libs/`.

Publishing a release (maintainers, GPG-signed to Maven Central):

```bash
./gradlew publish -PreleaseVersion=<version>
```

## 📄 License

LiteMC is released under the **Apache License 2.0** - see [LICENSE](LICENSE) for the full text.

> LiteMC is not an official Minecraft product and is not approved by or associated with Mojang or Microsoft.

<div align="center">

<img src="https://repobeats.axiom.co/api/embed/95bc0df32911aa92932809ef5d6d09cc0f36850f.svg" alt="Repobeats analytics image">

<sub>Maintained with ☕ by <a href="https://github.com/kotykua">kotykua</a></sub>

</div>
