# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

LiteMC is a Java 17 library (published as `io.github.kotykua:litemc`) for Minecraft: Java Edition launchers. It installs vanilla and modded clients into isolated game directories and launches them offline or with a Microsoft account. Single package `io.github.kotykua.litemc`, no subpackages. Only runtime dependency is Gson.

## Commands

```bash
./gradlew build                    # build + run tests (JUnit 5)
./gradlew test                     # tests only
./gradlew test --tests "io.github.kotykua.litemc.InstallerTest"            # one class
./gradlew test --tests "io.github.kotykua.litemc.InstallerTest.methodName" # one test
./gradlew jacocoTestReport         # coverage report in build/reports/jacoco
./gradlew publish -PreleaseVersion=1.0.0  # publish to Maven Central (signed, automatic release)
```

Tests are hermetic: all HTTP goes through `StubHttpClient` (src/test) which serves canned replies; no network is touched. `src/test/fixtures/installer` is compiled into the test source set as fixture installers for `ThirdPartyInstallerTest`.

## Architecture

`MinecraftLauncher` is the single public entry point. It composes internal collaborators, each owning one concern, and its secondary constructor injects every endpoint so tests can point everything at a stub:

- `ArtifactStore` — all downloads. Enforces HTTPS-only (loopback HTTP allowed), checks every redirect host, verifies SHA-1/size, downloads to a temp file and moves atomically, retries 3 times. All remote fetching funnels through here; nothing else does HTTP directly except the login/JDK flows.
- `Installer` — turns a version metadata JSON into the set of downloads (libraries filtered by `Platform`, natives extraction, assets, client JAR, logging config), runs them in parallel, and returns an `Installation`.
- `Installation` — a prepared client in its game directory; builds the JVM command line (classpath, main class, `LaunchOptions`, offline nickname or Microsoft account).
- `Metadata` — immutable Gson-parsed view of Mojang version JSON; other classes read it through `Metadata.required(...)` accessors rather than raw JsonObject.
- `LoaderCatalog` / `LoaderProfiles` — mod-loader version lists (Forge, NeoForge, Fabric, Quilt, LiteLoader) and per-loader profile JSON generation.
- `ThirdPartyInstaller` — runs Forge/NeoForge/OptiFine installer JARs as subprocesses.
- `OptiFineCatalog` (BMCLAPI), `ModrinthCatalog` (Modrinth API), `JdkCatalog` + `JdkInstaller` (Adoptium Temurin) — same pattern: catalog fetches metadata, installer downloads into the cache.
- `MicrosoftAccount` — OAuth 2.0 + PKCE browser sign-in, Xbox Live/XSTS token exchange, JSON persistence under `cache/accounts/microsoft/`, refresh. `MinecraftLauncher.microsoftLogin` is a package-private seam replaced in tests.

The shared cache directory (passed to `MinecraftLauncher`) holds version metadata, libraries, assets, JDKs, and accounts; installations only mirror what they need into their own game directory, and the same cache is reusable across installations.

`cache`/`store` design rule: `ArtifactStore.mirror` skips copying when the target already matches the checksum — reuse it instead of re-downloading.

## Conventions

- Everything is in one package; classes are `final` with Javadoc on public API. Internal classes are package-private.
- Endpoints are `URI` constants injected via constructors, never hardcoded at use sites.
- Tests stub HTTP at the `HttpClient` level and assert on real file contents and process behavior, not mocks of the classes under test.
- Gradle build script comments are in Ukrainian.
