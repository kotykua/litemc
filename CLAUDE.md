# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

LiteMC — a Java 17+ library (single Gradle project, group `io.github.kotykua`, version `1.0-SNAPSHOT`) that Minecraft Java Edition launchers embed to install and run vanilla and modded clients offline by player nickname. The only runtime dependency is Gson; everything else is the JDK (`java.net.http.HttpClient`, NIO, `ProcessBuilder`). Everything lives in one package, `io.github.kotykua.litemc`. The README is written in Ukrainian; code and Javadoc are in English.

## Commands

```bash
./gradlew build                 # compile + run all tests; JARs land in build/libs/
./gradlew test                  # tests only
./gradlew test --tests "io.github.kotykua.litemc.MinecraftLauncherTest"    # one class
./gradlew test --tests "io.github.kotykua.litemc.MinecraftLauncherTest.install"   # one method
./gradlew jacocoTestReport      # coverage report in build/reports/jacoco/
./gradlew publishToMavenLocal   # for consuming from a sibling launcher via includeBuild/mavenLocal
./gradlew clean build           # full clean rebuild
```

Tests are hermetic and offline: they use `StubHttpClient` (an in-process `HttpClient` double) and loopback `HttpServer`s. `src/test/fixtures/installer` is compiled into the test source set and packaged into generated fake Forge/OptiFine installer JARs by `ThirdPartyInstallerTest`. The security check in `ArtifactStore` permits plain HTTP only for `127.0.0.1` (what the loopback test servers rely on) — do not remove that exception.

## Architecture

`MinecraftLauncher` is the public facade. It fetches Mojang's version manifest (falling back to a cached copy in the cache directory when offline), resolves a version id to a `Metadata.Client` (parsed version JSON via Gson records in `Metadata`), and delegates:

- **`MinecraftLauncher(Path cacheDirectory)`** — constructor; the cache directory is shared across installs (`versions/`, `libraries/`, `assets/`, `installers/`, `metadata/`, `loaders/<loader>/...` per-version roots) so multiple game directories reuse one verified cache. Public entry points: `versions()`, `versionInfo(id)`, `installJdk()`, `installJdk(int)`, `installJdkFor(id)`, `install(versionId, gameDirectory[, progress])`, `install(Loader, mcVersion, loaderVersion, gameDirectory[, progress])`, `loaderVersions(Loader, mcVersion)`, `optiFineVersions([mcVersion])`, `installOptiFine(...)`, `modrinthProjects(category)`, `modrinthVersions(projectSlug, mcVersion)`, `installModrinth(category, projectSlug, mcVersion, gameDirectory[, progress])`.
- **`Installer`** turns a `Metadata.Client` into an `Installation`. It filters libraries by platform rules, collects downloads, fetches them in a fixed thread pool (16), mirrors virtual/`map_to_resources` assets into the game directory, and produces an `Installation.Layout` (classpath, natives, assets roots, logging config). Installing is idempotent: existing files matching checksum/size are reused, so `install()` also repairs.
- **`ArtifactStore`** owns all HTTP and file writes: HTTPS-only URLs (plus the 127.0.0.1 test exception), SHA-1/MD5/size verification, up to 3 attempts on retryable statuses (408/429/5xx), temp-file + atomic move for every write, path-traversal validation in `resolve()`, and `ensureMaven` for artifacts whose checksum comes from a `.sha1` sidecar. All cache mutations elsewhere should go through it.
- **`Installation`** (`gameDirectory`, `version()`): `launch(LaunchOptions, playerName)` builds the JVM command line — it expands modern `arguments` (with rule/feature resolution in `Platform`) or legacy `minecraftArguments`, generates an offline UUID from the nickname, extracts natives into a temp dir under the cache that is cleaned up when the process exits, merges stderr into stdout (callers must drain the stream), and substitutes classpath placeholders (unknown placeholders are an error).
- **Mod loaders** take two paths:
  - Profile-based (Fabric, Quilt via their meta APIs; LiteLoader via its catalog with host-pinned HTTP→HTTPS redirect handling): a loader profile `Metadata.Client` is merged over the vanilla one by `LoaderProfiles.merge` (combines JVM/game arguments incl. legacy string args, replaces libraries by Maven coordinate key), then installed normally.
  - Installer-based (Forge, NeoForge, OptiFine): the official installer JAR is downloaded and executed headlessly under `ThirdPartyInstaller` (file + JVM lock, seeded vanilla profile, `.installed` marker for reuse, 10-minute timeout, `installer.log`). OptiFine installers are fetched through BMCLAPI, which must return a matching `X-BMCLAPI-Hash` header, or run from a local JAR via the `OptiFineMain` trampoline class.
- **JDK toolchain** (`JdkCatalog`, `JdkInstaller`): `installJdk(majorVersion)` downloads a Temurin JDK release from `api.adoptium.net`, verifies checksums, extracts it under the cache, and returns the java executable path; `installJdkFor(versionId)` picks the JDK required by `VersionInfo.javaMajorVersion()`.
- `Installer.MissingInstallerOutput` during a loader install triggers one repair retry that re-runs the third-party installer (`installGenerated` in `MinecraftLauncher`).

Type visibility: public API = `MinecraftLauncher`, `Installation`, `LaunchOptions` (+ `LaunchOptions.Resolution`), `InstallProgress`, `VersionCatalog`, `VersionInfo`, `MicrosoftAccount`, `MicrosoftLoginProgress`, `Loader` (enum: FORGE, NEOFORGE, FABRIC, QUILT, LITELOADER), `OptiFineVersion`, `ModrinthProject`, `ModrinthVersion`, `ModrinthFile`. Everything else is package-private final classes (`ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `Metadata`, `OptiFineCatalog`, `ModrinthCatalog`, `Platform`, `ThirdPartyInstaller`, `JdkCatalog`, `JdkInstaller`). Keep new types package-private unless the API is meant to grow.

Usage example (also in README):

```java
var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));
var catalog = launcher.versions();
var version = launcher.versionInfo(catalog.latestRelease());
var installation = launcher.install(version.id(), Path.of("instances", "vanilla"), progress -> {});
var options = new LaunchOptions(Path.of("/path/to/java"), 2048);
var game = installation.launch(options, "Player");
```

No Cursor or Copilot rules exist in this repo.