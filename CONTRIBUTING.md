# Contributing to LiteMC

Thank you for your interest in contributing to **LiteMC**! We welcome bug reports, feature suggestions, documentation improvements, and pull requests.

Please take a moment to review these guidelines to help keep the codebase clean, secure, and consistent.

---

## 📋 Table of Contents

- [Development Environment](#development-environment)
- [Project Architecture](#project-architecture)
- [Coding Standards & Security Rules](#coding-standards--security-rules)
- [Testing](#testing)
- [Pull Request Process](#pull-request-process)
- [Reporting Issues](#reporting-issues)

---

## 🛠 Development Environment

### Prerequisites
- **Java Development Kit (JDK) 17 or higher**
- **Git**

### Setup & Build
1. Fork and clone the repository:
   ```bash
   git clone https://github.com/kotykua/litemc.git
   cd litemc
   ```
2. Build the project and run the test suite using the Gradle wrapper (Gradle 9.8):
   ```bash
   ./gradlew build
   ```
   *(On Windows, use `gradlew.bat build`)*

---

## 🏗 Project Architecture

All source files live in `io.github.kotykua.litemc`. When adding or modifying functionality, keep the boundary between public API and internal implementation intact:

- **Public API (`public` classes/records/enums):**
  - `MinecraftLauncher` — Main entry point for catalogs, installations, JDK management, and authentication.
  - `Installation` & `LaunchOptions` — Prepared client representation and process launch configuration.
  - `MicrosoftAccount` & `MicrosoftLoginProgress` — OAuth 2.0 + PKCE authentication flow and token lifecycle.
  - `Loader`, `OptiFineVersion`, `ModrinthProject`, `ModrinthVersion`, `ModrinthFile`, `VersionCatalog`, `VersionInfo`, `InstallProgress` — Data models and enums.
- **Package-Private Internals (`final class` / package-private):**
  - `ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `ThirdPartyInstaller`, `OptiFineCatalog`, `ModrinthCatalog`, `JdkCatalog`, `JdkInstaller`, `Metadata`, `MavenArtifact`, `Platform`.
  - **Rule:** Do not expose internal classes as `public` unless strictly necessary for the public API surface.

---

## 📐 Coding Standards & Security Rules

LiteMC is designed to be lightweight, reliable, and safe when dealing with untrusted remote manifests and archives. Please follow these conventions:

### 1. Minimal Dependencies
- Keep external dependencies to a strict minimum (currently only `com.google.code.gson:gson`). Prefer standard Java 17+ APIs (`java.net.http.HttpClient`, `java.nio.file`, `java.util.zip`, `java.util.HexFormat`, etc.).

### 2. Modern Java Idioms
- Use `record`s for immutable data carriers and `final` classes for stateless or internal services.
- Use `Objects.requireNonNull(...)` for public API preconditions and `Metadata.required(...)` when parsing JSON payloads.
- Parse JSON strictly using `Metadata.GSON` (`Strictness.STRICT`).

### 3. Path Traversal & Archive Safety
- **Never** resolve untrusted file names or relative paths directly with `Path.resolve()`. Always sanitize them through `ArtifactStore.resolve(root, name)` or `LoaderCatalog.segment(name)`.
- When extracting `.zip` or `.jar` files, always guard against **Zip Slip** by normalizing paths and verifying `resolved.startsWith(base)`.

### 4. File Operations & Downloads
- Write and download files atomically using temporary `.part` files and `ATOMIC_MOVE` (via `ArtifactStore`) so interrupted operations never leave corrupted files behind.
- Enforce **HTTPS-only** URLs and redirect chains (allowing `http://127.0.0.1` solely for local OAuth callbacks and test stubs).
- Always verify file sizes and cryptographic checksums (MD5, SHA-1, or SHA-256) where provided.

### 5. Threading & Process Management
- Ensure external processes (third-party installers, `tar`, etc.) have strict timeouts and clean up descendant processes in `finally` blocks.
- Keep `MinecraftLauncher` thread-safe and document thread expectations on listeners (e.g., `InstallProgress` callbacks).

---

## 🧪 Testing

- Tests use **JUnit** (`org.junit.jupiter`) and run via `./gradlew test`.
- Avoid making live network requests to Mojang, Microsoft, Adoptium, Modrinth, or BMCLAPI in unit tests. Instead, use local HTTP test stubs (all catalog and launcher constructors accept custom `URI` endpoints and `HttpClient` instances for this purpose).
- Check code coverage locally using JaCoCo:
  ```bash
  ./gradlew test jacocoTestReport
  ```
  Reports are generated in `build/reports/jacoco/`.

---

## 🚀 Pull Request Process

1. **Create a feature branch** from `master`:
   ```bash
   git checkout -b feat/your-feature-name
   ```
2. **Write clear, focused commits** with descriptive messages.
3. **Add or update tests** covering new behavior, edge cases, and error paths.
4. **Update `README.md`** if you introduce or change any public API methods or behaviors.
5. **Verify the build** passes cleanly with zero warnings or test failures:
   ```bash
   ./gradlew check
   ```
6. **Open a Pull Request** describing:
   - What problem your change solves or what feature it adds.
   - How it was tested.
   - Any breaking changes to the public API.

---

## 🐛 Reporting Issues

When opening an issue, please include:
- **LiteMC version / commit hash** and **JDK version** (`java -version`).
- **Operating System & Architecture** (e.g., Linux x64, Windows x64, macOS aarch64).
- **Minecraft version & Loader** (if applicable).
- **Minimal reproducible code snippet** and full stack trace (make sure to redact any Microsoft OAuth tokens or client secrets!).

---

## 📄 License

By contributing to LiteMC, you agree that your contributions will be licensed under the **Apache License 2.0**.
