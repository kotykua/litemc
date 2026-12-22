# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Commands

Build and run tests (what CI runs via `.github/workflows/gradle.yml`):

```bash
./gradlew build
```

Full verification (tests + JaCoCo coverage verification; javadoc has doclint disabled via `Xdoclint:none`):

```bash
./gradlew check
```

Run a single test class:

```bash
./gradlew test --tests 'io.github.kotykua.litemc.MinecraftLauncherTest'
```

JaCoCo report goes to `build/reports/jacoco/`. The built JAR lands in `build/libs/`.

Publish to Maven Central (maintainer only, requires secrets):

```bash
./gradlew publishToMavenCentral -PreleaseVersion=1.0.0 --no-configuration-cache
```

JDK 17+ is required; Gradle 9.8 runs via the wrapper (`gradlew.bat` on Windows). Tests use JUnit 5. Do not run unit tests against live Mojang/Microsoft/Adoptium/Modrinth/BMCLAPI endpoints — catalogs and `MinecraftLauncher` accept custom `URI` endpoints and `HttpClient` instances; use local stubs (`StubHttpClient`) and fixtures in `src/test/fixtures/installer`.

## Architecture

All code lives in `io.github.kotykua.litemc`. Keep the public/internal boundary intact.

**Public API** — `public` classes/records/enums:
- `MinecraftLauncher` — entry point: version catalogs, installation, loaders, OptiFine, Modrinth, JDK installation (`installJdk()` / `installJdkFor(version)`), Microsoft sign-in (`loginMicrosoft`).
- `Installation` — prepared client in its own game directory; `launch(LaunchOptions, String)` for offline nickname (1–16 printable ASCII, no spaces), `launch(LaunchOptions, MicrosoftAccount)` for online launch.
- `LaunchOptions` (+ `LaunchOptions.Resolution`) — Java executable, max heap (MiB), window resolution, extra JVM arguments.
- `MicrosoftAccount`, `MicrosoftLoginProgress` — OAuth 2.0 + PKCE browser login, Xbox Live/XSTS token exchange, save/load/refresh; accounts stored under `cache/accounts/microsoft/<uuid>.json`.
- Data models/enums: `VersionCatalog`, `VersionInfo` (`javaMajorVersion()`), `Loader` (`FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER`), `OptiFineVersion`, `ModrinthProject`/`Version`/`File`, `InstallProgress`.

**Package-private internals** (`final class`): `ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `ThirdPartyInstaller`, `OptiFineCatalog`, `ModrinthCatalog`, `JdkCatalog`, `JdkInstaller`, `Metadata`, `MavenArtifact`, `Platform`. Do not expose internals as `public` unless strictly necessary.

Key flows:
- Downloads go through `ArtifactStore`: HTTPS-only (loopback HTTP allowed only for OAuth callbacks/test stubs), redirect-chain validation, checksum + size verification, 3 retries, atomic `.part` + `ATOMIC_MOVE` writes; `Installer` runs 16 parallel downloads.
- Loaders/OptiFine/Modrinth each have their own catalog hitting official metadata APIs; `ThirdPartyInstaller` runs Forge/OptiFine installer JARs with a 10-minute timeout and a process lock.
- JDKs are Eclipse Temurin builds from the Adoptium API, extracted into `cache/jdks`.
- JSON is parsed strictly with `Metadata.GSON` (`Strictness.STRICT`); data carriers are `record`s; use `Objects.requireNonNull(...)` for public API preconditions and `Metadata.required(...)` when parsing JSON.
- Guard against Zip Slip: never `Path.resolve()` untrusted names directly — sanitize via `ArtifactStore.resolve(root, name)` or `LoaderCatalog.segment(name)`, and verify `resolved.startsWith(base)`.

## Repository rules

- No CI lint plugin is configured; Qodana runs in `.github/workflows/qodana.yml` and CodeQL in `codeql.yml`.
- Do not add Claude attribution to commit messages or PR descriptions (no `Co-Authored-By: Claude ...`, no "Generated with Claude Code" signatures).
- Update `README.md` when public API methods or behaviors change.
- Create feature branches from `master`; verify with `./gradlew check` before opening a PR.
- Minimal dependencies: only `com.google.code.gson:gson`; prefer standard Java 17+ APIs (`java.net.http.HttpClient`, `java.nio.file`, `java.util.zip`, `java.util.HexFormat`).
