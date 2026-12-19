# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

LiteMC — a Java 17+ library (single Gradle project, group `io.github.kotykua`) that Minecraft Java Edition launchers embed to install and run vanilla and modded clients offline by player nickname. The only runtime dependency is Gson; everything else is the JDK (`java.net.http.HttpClient`, NIO, `ProcessBuilder`). The README is written in Ukrainian; code and Javadoc are in English.

## Commands

```bash
./gradlew build                 # compile + run all tests; JARs land in build/libs/
./gradlew test                  # tests only
./gradlew test --tests "io.github.kotykua.litemc.LauncherTest"              # one class
./gradlew test --tests "io.github.kotykua.litemc.LauncherTest.methodName"   # one method
./gradlew jacocoTestReport     # coverage report in build/reports/jacoco/
./gradlew publishToMavenLocal  # for consuming from a sibling launcher via includeBuild/mavenLocal
```

Tests are hermetic and offline: they use `StubHttpClient` (an in-process `HttpClient` double) and loopback `HttpServer`s. The security check in `ArtifactStore` permits plain HTTP only for `127.0.0.1`, which is what tests rely on — do not remove that loopback exception. `src/test/fixtures/installer` is compiled into the test source set and packaged into generated fake Forge/OptiFine installer JARs by `ThirdPartyInstallerTest`.

## Architecture

Everything lives in one package, `io.github.kotykua.litemc`. The public API is small (`MinecraftLauncher`, `Installation`, `LaunchOptions`, `InstallProgress`, `VersionCatalog`, `VersionInfo`, `Loader`, `OptiFineVersion`); all other types are package-private and guarded by `PublicApiContractTest`, which pins the public surface — keep new types package-private unless the API is meant to grow.

`MinecraftLauncher` is the facade. It fetches Mojang's version manifest (falling back to a cached copy in the cache directory when offline), resolves a version id to a `Metadata.Client` (the parsed version JSON, via Gson records in `Metadata`), and delegates:

- **`Installer`** turns a `Metadata.Client` into an `Installation`. It filters libraries by platform rules, collects downloads, fetches them in a fixed thread pool (16), mirrors virtual/`map_to_resources` assets into the game directory, and produces an `Installation.Layout` (classpath, natives, assets roots, logging config). Installing is idempotent: existing files matching checksum/size are reused, so `install()` also repairs.
- **`ArtifactStore`** owns all HTTP and file writes: HTTPS-only URLs (plus the 127.0.0.1 test exception), SHA-1/MD5/size verification, up to 3 attempts on retryable statuses (408/429/5xx), temp-file + atomic move for every write, path-traversal validation in `resolve()`, and `ensureMaven` for artifacts whose checksum comes from a `.sha1` sidecar. All cache mutations elsewhere should go through it.
- **`Installation.launch()`** builds the JVM command line: it expands modern `arguments` (with rule/feature resolution in `Platform`) or legacy `minecraftArguments`, generates an offline UUID from the nickname, extracts natives into a temp dir under the cache that is cleaned up when the process exits, and merges stderr into stdout (callers must drain the stream). Classpath substitution happens by placeholder name; unknown placeholders are an error.
- **Mod loaders** take two paths:
  - Profile-based (Fabric, Quilt via their meta APIs; LiteLoader via its catalog with host-pinned HTTP→HTTPS redirect handling in `ensureLiteLoader`): a loader profile `Metadata.Client` is merged over the vanilla one by `LoaderProfiles.merge`, which combines JVM/game arguments (including legacy string args) and replaces libraries by Maven coordinate key, then installed normally.
  - Installer-based (Forge, NeoForge, OptiFine): the official installer JAR is downloaded and executed headlessly under `ThirdPartyInstaller` (file + JVM lock, seeded vanilla profile, `.installed` marker for reuse, 10-minute timeout, `installer.log`). OptiFine installers are fetched through BMCLAPI, which must return a matching `X-BMCLAPI-Hash` header, or run from a local JAR via the `OptiFineMain` trampoline class.
  - `Installer.MissingInstallerOutput` during a loader install triggers one repair retry that re-runs the third-party installer (`installGenerated` in `MinecraftLauncher`).

Everything downloadable is shared through the launcher's `cacheDirectory` (`versions/`, `libraries/`, `assets/`, `installers/`, `metadata/`, `loaders/<loader>/...` per-version roots) so multiple game directories reuse one verified cache.
