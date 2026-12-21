# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Commands

The project is a Gradle (Kotlin DSL) Java 17+ library; Gradle 9.8 runs from the wrapper.

- `./gradlew build` — compile, run tests, and assemble the JAR (`build/libs/`).
- `./gradlew test` — run the JUnit 5 test suite.
- `./gradlew test --tests "io.github.kotykua.litemc.MinecraftLauncherTest"` — run a single test class (use `--tests "ClassName#methodName"` for one method).
- `./gradlew check` — full verification (build plus checks; run before opening a PR).
- `./gradlew jacocoTestReport` — coverage report in `build/reports/jacoco/`.

The repo's global CLAUDE.md wraps shell commands through `rtk` (token-optimizing proxy), so plain commands like `git status` are rewritten automatically — do not add `rtk` prefixes yourself. Avoid committing any `Co-Authored-By: Claude` attribution; GitHub must not show Claude as a co-author.

## Architecture

All code lives in `io.github.kotykua.litemc` (`src/main/java`). `MinecraftLauncher` is the entry point: it owns the shared download cache, the Mojang version catalog, loaders, OptiFine, Modrinth, Temurin JDK installs, and Microsoft login.

Public API surface (keep these public; do not expand unless necessary):
- `MinecraftLauncher`, `Installation`, `LaunchOptions` (+ `LaunchOptions.Resolution`)
- `VersionCatalog`, `VersionInfo`, `InstallProgress`
- `Loader`, `OptiFineVersion`, `ModrinthProject`, `ModrinthVersion`, `ModrinthFile`
- `MicrosoftAccount`, `MicrosoftLoginProgress`

Everything else (`ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `ThirdPartyInstaller`, `OptiFineCatalog`, `ModrinthCatalog`, `JdkCatalog`, `JdkInstaller`, `Metadata`, `MavenArtifact`, `Platform`) is package-private/internal. Do not expose internals as `public`.

Key invariants to preserve when editing:
- JSON is parsed strictly via `Metadata.GSON` (`Strictness.STRICT`); use `Metadata.required(...)` for JSON payload fields and `Objects.requireNonNull(...)` for public API preconditions.
- Untrusted archive/file names must never be passed raw to `Path.resolve()`; sanitize through `ArtifactStore.resolve(root, name)` or `LoaderCatalog.segment(name)`, and guard zip/jar extraction against Zip Slip (`resolved.startsWith(base)`).
- Downloads are atomic: write to `.part` files and move with `ATOMIC_MOVE` via `ArtifactStore` so interrupted operations never leave corrupted files.
- HTTPS-only URLs and redirect chains; `http://127.0.0.1` is allowed only for local OAuth callbacks and test stubs.
- Verify sizes and checksums (MD5/SHA-1/SHA-256) where provided; external processes (installers, `tar`) need strict timeouts and `finally`-block cleanup of descendants.

Tests (`src/test/java`) use JUnit 5 and must not hit live Mojang/Microsoft/Adoptium/Modrinth/BMCLAPI endpoints — catalog and launcher constructors accept custom `URI` endpoints and `HttpClient` instances for local stubs (`StubHttpClient`). Test installer fixtures live in `src/test/fixtures/installer` and are wired into the test source set by `build.gradle.kts`.

If you add or change a public API method or behavior, update `README.md` accordingly. Commit messages use the repo's existing style (Ukrainian, sentence case); do not append Claude co-authorship attribution.
