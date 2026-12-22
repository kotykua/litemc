# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

LiteMC is a small Java library (JDK 17+, Gradle 9.8 via wrapper) for Minecraft: Java Edition launchers. It installs vanilla and modded clients into isolated game directories and launches them with an offline nickname or a Microsoft (Xbox/MSA) account. Published to Maven Central as `io.github.kotykua:litemc`; group/version come from `build.gradle.kts` (version overridable with `-PreleaseVersion=...`).

## Commands

Build and run tests (this is what CI runs in `.github/workflows/gradle.yml`):

```bash
./gradlew build
```

Full verification (tests + JaCoCo coverage + javadoc lint):

```bash
./gradlew check
```

Run a single test class:

```bash
./gradlew test --tests 'io.github.kotykua.litemc.MinecraftLauncherTest'
```

Run with JaCoCo report (`build/reports/jacoco/`):

```bash
./gradlew test jacocoTestReport
```

Publish to Maven Central (maintainer only, requires secrets):

```bash
./gradlew publishToMavenCentral -PreleaseVersion=1.0.0 --no-configuration-cache
```

Tests use JUnit 5 (`org.junit.jupiter`) via `./gradlew test`. Do not make live network requests to Mojang, Microsoft, Adoptium, Modrinth, or BMCLAPI in unit tests — use local HTTP test stubs; catalog and launcher constructors accept custom `URI` endpoints and `HttpClient` instances. Test fixtures live in `src/test/fixtures/installer` (compiled into the test source set) alongside helpers such as `StubHttpClient` and `SimulatedAtomicMoveFileSystem`.

## Architecture

All code lives in `io.github.kotykua.litemc`. Keep the public/internal boundary intact:

**Public API** — `public` classes/records/enums:
- `MinecraftLauncher` — entry point: version catalogs, installation, loaders, OptiFine, Modrinth, JDK installation (`installJdk()` / `installJdkFor(version)`), Microsoft sign-in (`loginMicrosoft`).
- `Installation` — prepared client in its own game directory; `launch(LaunchOptions, String)` for offline nickname, `launch(LaunchOptions, MicrosoftAccount)` for online.
- `LaunchOptions` (+ `LaunchOptions.Resolution`) — Java executable, max heap (MiB), window resolution, extra JVM arguments.
- `MicrosoftAccount`, `MicrosoftLoginProgress` — OAuth 2.0 + PKCE browser login, Xbox Live/XSTS token exchange, save/load/refresh; accounts stored under `cache/accounts/microsoft/<uuid>.json`.
- Data models/enums: `VersionCatalog`, `VersionInfo`, `Loader` (`FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER`), `OptiFineVersion`, `ModrinthProject/Version/File`, `InstallProgress`, `Installation`.

**Package-private internals** (`final class`): `ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `ThirdPartyInstaller`, `OptiFineCatalog`, `ModrinthCatalog`, `JdkCatalog`, `JdkInstaller`, `Metadata`, `MavenArtifact`, `Platform`. Do not expose internals as `public` unless strictly necessary.

Key flows:
- Downloads go through `ArtifactStore`: HTTPS-only (loopback HTTP allowed only for OAuth callbacks/test stubs), redirect-chain validation, checksum + size verification, 3 retries, atomic `.part` + `ATOMIC_MOVE` writes; `Installer` runs 16 parallel downloads.
- Loaders/OptiFine/Modrinth each have their own catalog hitting the official metadata APIs (Fabric/Quilt/Forge/NeoForge/LiteLoader, BMCLAPI, api.modrinth.com); `ThirdPartyInstaller` runs Forge/OptiFine installer JARs with a 10-minute timeout and a process lock.
- JDKs are Eclipse Temurin builds from the Adoptium API, extracted into `cache/jdks`.
- JSON is parsed strictly with `Metadata.GSON` (`Strictness.STRICT`); data carriers are `record`s; use `Objects.requireNonNull(...)` for public API preconditions and `Metadata.required(...)` when parsing JSON.
- Guard against Zip Slip: never `Path.resolve()` untrusted names directly — sanitize via `ArtifactStore.resolve(root, name)` or `LoaderCatalog.segment(name)`, and verify `resolved.startsWith(base)`.

## Repository rules

- No CI lint plugin is configured; Qodana runs in `.github/workflows/qodana.yml` and CodeQL in `codeql.yml`.
- Do not add Claude attribution to commit messages or PR descriptions (no `Co-Authored-By: Claude ...`, no "Generated with Claude Code" signatures).
- Update `README.md` when public API methods or behaviors change.
- Create feature branches from `master`; verify with `./gradlew check` before opening a PR.