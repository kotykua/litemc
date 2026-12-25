<div align="center">

# LiteMC

**A Java library for building Minecraft: Java Edition launchers.**

Install vanilla and modded clients into isolated game directories and launch them
with an offline nickname or a Microsoft (Xbox) account — no bundled launcher
executable, just a small library for *your* launcher.

<p>
  <a href="https://central.sonatype.com/artifact/io.github.kotykua/litemc"><img src="https://img.shields.io/maven-central/v/io.github.kotykua/litemc?style=for-the-badge&logo=apachemaven&logoColor=white&label=Maven%20Central&color=C71A36" alt="Maven Central"></a>
  <a href="https://javadoc.io/doc/io.github.kotykua/litemc"><img src="https://img.shields.io/badge/Javadoc-latest-5272B4?style=for-the-badge&logo=readthedocs&logoColor=white" alt="Javadoc"></a>
  <img src="https://img.shields.io/badge/Java-17%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white" alt="Java 17+">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-4caf50?style=for-the-badge" alt="Apache 2.0 License"></a>
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/github/stars/kotykua/litemc?style=for-the-badge&logo=github&color=24292f" alt="GitHub stars"></a>
  <a href="https://sonarcloud.io/summary/new_code?id=kotykua_litemc"><img src="https://sonarcloud.io/api/project_badges/measure?project=kotykua_litemc&metric=sqale_rating" alt="Maintainability Rating"></a>
</p>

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

- 📦 **Vanilla clients** — install any version from Mojang's manifest (release, snapshot, old_beta, old_alpha) with SHA-1-verified downloads.
- 🔌 **Mod loaders** — Forge, NeoForge, Fabric, Quilt, and LiteLoader via their official metadata APIs and installers.
- 🌫️ **OptiFine** — build discovery via BMCLAPI with server-checksum verification and installer JAR validation; local installer JARs work too.
- 🧩 **Modrinth content** — mods, resource packs, data packs, shaders, and modpacks installed into the right game-folder automatically.
- 🧩 **CurseForge content** — mods, modpacks, resource packs, shaders, worlds, and data packs installed into the right game-folder automatically.
- ☕ **JDK management** — fetch Eclipse Temurin JDKs from Adoptium, either a specific major version or the one a game version requires.
- 🔐 **Microsoft accounts** — browser sign-in (OAuth 2.0 + PKCE), Xbox Live/XSTS token exchange, persisted accounts with token refresh.
- 🎮 **Client launch** — offline nickname or online account; `LaunchOptions` controls heap size, window resolution, and extra JVM flags.
- ⚙️ **Reliable downloads** — 16 parallel downloads, MD5/SHA-1/SHA-256 + size verification, atomic file replacement, retries, HTTPS-only redirect chains.

## 📋 Requirements

| | |
|---|---|
| **Java** | 17+ (for the library; the game's own Java is handled by `installJdk…()`) |
| **OS** | Windows, macOS, Linux |
| **Dependencies** | [Gson](https://github.com/google/gson) — the only one |
| **Network** | needed on first install; manifests, metadata, and files are cached afterwards |
| **`tar`** | required on Linux/macOS to unpack `.tar.gz` JDK archives |

## 📦 Installation

LiteMC is on [Maven Central](https://central.sonatype.com/artifact/io.github.kotykua/litemc) — no extra repositories needed.

<details open>
<summary><b>Gradle (Kotlin DSL)</b></summary>

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.kotykua:litemc:1.0.4")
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
    implementation 'io.github.kotykua:litemc:1.0.4'
}
```
</details>

<details>
<summary><b>Maven</b></summary>

```xml
<dependency>
    <groupId>io.github.kotykua</groupId>
    <artifactId>litemc</artifactId>
    <version>1.0.4</version>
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

Then add `mavenLocal()` to your repositories and depend on `io.github.kotykua:litemc:1.0-SNAPSHOT`.
</details>

## 🚀 Quick Start

```java
import io.github.kotykua.litemc.LaunchOptions;
import io.github.kotykua.litemc.MinecraftLauncher;
import io.github.kotykua.litemc.VersionInfo;

import java.nio.file.Path;

public class Main {
    public static void main(String[] args) throws Exception {
        // Shared cache: metadata, libraries, and assets are reused across instances.
        var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));

        // Pick the latest release — nothing is downloaded yet.
        VersionInfo version = launcher.versionInfo(launcher.versions().latestRelease());

        // Install the exact Temurin JDK this Minecraft version requires.
        Path jdk = launcher.installJdkFor(version.id());

        // Install the client into its own game directory, with per-file progress.
        var installation = launcher.install(version.id(), Path.of("instances", "vanilla"),
                progress -> System.out.printf("%d/%d %s%n",
                        progress.completed(), progress.total(), progress.file()));

        // Launch with an offline nickname (1–16 printable ASCII characters, no spaces).
        var options = new LaunchOptions(jdk.resolve("bin/java"), 2048);
        Process game = installation.launch(options, "Player");

        // stderr is merged into stdout — drain it while the game runs.
        game.getInputStream().transferTo(System.out);
        System.out.println("Exit code: " + game.waitFor());
    }
}
```

> 💡 On Windows, use `jdk.resolve("bin/java.exe")`.

## 📖 Usage

### 🔌 Mod loaders

```java
import io.github.kotykua.litemc.Loader;

// Available builds, newest first: FORGE, NEOFORGE, FABRIC, QUILT, LITELOADER.
List<String> builds = launcher.loaderVersions(Loader.FABRIC, "1.20.1");

var fabric = launcher.install(Loader.FABRIC, "1.20.1", builds.get(0),
        Path.of("instances", "fabric"));

Process game = fabric.launch(options, "MyNickname");
```

Forge and NeoForge installers run headlessly in an isolated directory under
`cache/loaders/`; their libraries never pollute the vanilla ones.

### 🌫️ OptiFine

```java
// From the BMCLAPI catalog — skip preview/beta/alpha builds:
var build = launcher.optiFineVersions("1.20.1").stream()
        .filter(v -> !v.isPreview())
        .findFirst()
        .orElseThrow();
var optifine = launcher.installOptiFine(build, Path.of("instances", "optifine"));

// …or from a locally downloaded installer JAR:
var local = launcher.installOptiFine("1.20.1",
        Path.of("downloads", "optifine-installer.jar"),
        Path.of("instances", "optifine"));
```

### 🧩 Modrinth content

```java
// Browse projects of a category:
List<ModrinthProject> mods = launcher.modrinthProjects("mod");

// Inspect versions compatible with a game version:
List<ModrinthVersion> versions = launcher.modrinthVersions("sodium", "1.20.1");

// Install the latest release-channel build into the game directory:
List<Path> files = launcher.installModrinth("mod", "sodium", "1.20.1",
        Path.of("instances", "sodium"));
// Install a modpack (.mrpack). The pack's minecraft dependency must
// match the requested version; declared loaders are installed,
// and the pack's client files and overrides are deployed
// into the game directory.
ModpackInstallation pack = launcher.installModpack("my-pack", "1.20.1",
        Path.of("instances", "my-pack"));
Installation game = pack.installation();
List<Path> files = pack.files();
```

The pack archive is cached at `cache/modpacks/<versionId>/` and reused when it already matches.

| Category | Game folder |
|---|---|
| `mod` | `mods/` |
| `resourcepack` | `resourcepacks/` |
| `datapack` | `datapacks/` |
| `shader` | `shaderpacks/` |
| `modpack` | `modpacks/` (or the game directory when a .mrpack is installed) |

### 🧩 CurseForge content

CurseForge requires an API key from [console.curseforge.com](https://console.curseforge.com/):

```java
// The second constructor argument is the CurseForge API key.
var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"), "YOUR_CURSEFORGE_API_KEY");

// Browse projects of a class:
List<CurseForgeProject> mods = launcher.curseForgeProjects("mod");

// Inspect files compatible with a game version:
List<CurseForgeFile> files = launcher.curseForgeFiles("mod", "jei", "1.20.1");

// Install the files into the game directory class folder:
List<Path> installed = launcher.installCurseForge("mod", "jei", "1.20.1",
        Path.of("instances", "jei"));
```

| Class | Game folder |
|---|---|
| `mod` | `mods/` |
| `modpack` | `modpacks/` |
| `resourcepack` | `resourcepacks/` |
| `shader` | `shaderpacks/` |
| `world` | `worlds/` |
| `datapack` | `datapacks/` |

Files are verified by their SHA-1 (or MD5 where SHA-1 is absent) checksums; server packs and files that
do not support the requested game version are skipped.

### 🔐 Microsoft accounts

```java
// Interactive browser sign-in (OAuth 2.0 + PKCE, loopback redirect).
// clientId = your Azure application (public client) ID.
var account = launcher.loginMicrosoft("YOUR_CLIENT_ID", progress -> {
    if (progress.stage() == MicrosoftLoginProgress.Stage.BROWSER_URL) {
        System.out.println("Open: " + progress.url());
    }
});

Process game = installation.launch(options, account);
```

Accounts are saved to `cache/accounts/microsoft/<uuid>.json` (owner-only permissions
on POSIX). Minecraft access tokens expire after ~24 hours — restore and refresh later:

```java
var saved = MicrosoftAccount.load(Path.of("launcher-data", "cache",
        "accounts", "microsoft", account.uuid() + ".json"));
var fresh = saved.refresh();   // returns a new account; the old one is unchanged
fresh.save(Path.of("launcher-data", "cache", "accounts", "microsoft",
        fresh.uuid() + ".json"));
```

### ☕ JDK management

```java
Path jdk17 = launcher.installJdk();             // latest Temurin 17 (default)
Path jdk21 = launcher.installJdk(21);           // any major version
Path auto  = launcher.installJdkFor("1.21.4");  // whatever that version requires
```

JDKs land in `cache/jdks/temurin-<version>/` and are downloaded only once.

### 🎮 Launch options

```java
var options = new LaunchOptions(
        jdk.resolve("bin/java"),
        4096,                                     // max heap, MiB
        new LaunchOptions.Resolution(1280, 720),  // optional window size
        List.of("-XX:+UseZGC"));                  // extra JVM arguments

Process game = installation.launch(options, account); // or a nickname
```

Launching fails fast if the selected Java executable is older than the major
version the game requires. Each run extracts natives into a temporary directory
that is cleaned up automatically when the process exits.

## 🧭 API Overview

All public classes live in `io.github.kotykua.litemc`.

| Class | Purpose |
|---|---|
| `MinecraftLauncher` | Entry point: version catalog, installation, loaders, OptiFine, Modrinth, CurseForge, JDKs, Microsoft sign-in |
| `Installation` | A prepared client in its own game directory — `launch(options, nickname)` or `launch(options, account)` |
| `LaunchOptions` (+ `Resolution`) | Java executable, max heap (MiB), optional resolution, extra JVM arguments |
| `VersionCatalog` | `latestRelease()`, `latestSnapshot()`, `versions()`, `require(id)` |
| `VersionInfo` | Version ID, type, required Java major version |
| `Loader` | `FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER` |
| `OptiFineVersion` | BMCLAPI build descriptor; `isPreview()` |
| `ModrinthProject` / `ModrinthVersion` / `ModrinthFile` | Modrinth projects, versions, and their files |
| `CurseForgeProject` / `CurseForgeFile` | CurseForge projects and their downloadable files |
| `MicrosoftAccount` / `MicrosoftLoginProgress` | Sign-in, `save` / `load` / `refresh`; login stages |
| `InstallProgress` | Per-file progress: `completed()`, `total()`, `file()`, `downloaded()` |

I/O methods throw `IOException` / `InterruptedException`; unknown IDs or invalid
arguments fail with `IllegalArgumentException`. Everything else — download
plumbing, metadata parsing, third-party installer runners — is package-private.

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
├── jdks/temurin-<version>/       # installed JDKs
└── accounts/microsoft/<uuid>.json
```

## 🔒 Security & Reliability

- **HTTPS-only downloads** — every hop of every redirect chain is re-validated.
- **Checksums everywhere** — MD5 / SHA-1 / SHA-256 plus file size, verified *before* a file is moved into place; Maven artifacts without a checksum require a trusted `.sha1` sidecar.
- **Atomic writes & retries** — temp file → atomic move, transient failures retried with backoff, 16 parallel downloads.
- **Zip-Slip-safe extraction** — natives and JDK archives cannot escape their target directory; metadata paths are validated against traversal.
- **OAuth 2.0 + PKCE (S256)** — random `state`, loopback-only redirect receiver; account files are `0600` on POSIX.
- **Offline-friendly** — cached manifests and loader catalogs are used when the network is unavailable.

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
./gradlew publish -PreleaseVersion=1.0.5
```

## 📄 License

LiteMC is released under the **Apache License 2.0** — see [LICENSE](LICENSE) for the full text.

> LiteMC is not an official Minecraft product and is not approved by or associated with Mojang or Microsoft.

<div align="center">

<img src="https://repobeats.axiom.co/api/embed/95bc0df32911aa92932809ef5d6d09cc0f36850f.svg" alt="Repobeats analytics image">

<sub>Maintained with ☕ by <a href="https://github.com/kotykua">kotykua</a></sub>

</div>
