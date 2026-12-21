<div align="center">

# LiteMC

**Java-бібліотека для лаунчерів Minecraft: Java Edition.** Встановлює ванільні й модифіковані клієнти в ізольовані ігрові папки і запускає їх під нікнеймом або обліковим записом Microsoft (Xbox).

<p align="center">
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/badge/Java-17%2B-007396?logo=java&logoColor=white&style=for-the-badge" alt="Java 17+"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-4caf50?style=for-the-badge" alt="Apache License 2.0"></a>
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/badge/GitHub-kotykua%2Flitemc-24292f?logo=github&logoColor=white&style=for-the-badge" alt="GitHub репозиторій"></a>
</p>

<p align="center">
  [Можливості](#можливості) • [Встановлення](#встановлення) • [Швидкий старт](#швидкий-старт) • [Використання](#використання) • [Огляд API](#огляд-api) • [Збірка](#збірка) • [Ліцензія](#ліцензія)
</p>

</div>

LiteMC — це невелика бібліотека з мінімальною залежністю для лаунчерів Minecraft: Java Edition. Вона встановлює ванільні й модифіковані клієнти в ізольовані ігрові папки і запускає їх з офлайн-нікнеймом або обліковим записом Microsoft (Xbox/MSA) — бібліотека для вашого лаунчера без вбудованого клієнта.

## Можливості

- 📦 **Ванільні клієнти** — встановлення версій Minecraft Java Edition з маніфесту версій Mojang (release, snapshot, old_beta, old_alpha) з перевіркою SHA-1 завантажень.
- 🔌 **Модлоадери** — Forge, NeoForge, Fabric, Quilt і LiteLoader через офіційні API метаданих та інсталятори.
- 🌫️ **OptiFine** — пошук збірок через BMCLAPI з перевіркою SHA-1, наданою сервером, та валідацією інсталяторного JAR; підтримка локальних інсталяторних JAR.
- 🧩 **Контент з Modrinth** — встановлення модів, ресурс-паків, даних-паків, шейдерів і мод-паків у відповідні папки ігрового каталогу.
- ☕ **Встановлення JDK** — завантаження Eclipse Temurin JDK з Adoptium API для поточної платформи (`installJdk()`, `installJdkFor(version)`).
- 🔐 **Облікові записи Microsoft** — інтерактивний вхід MSA/Xbox у браузері (OAuth 2.0 + PKCE), обмін токенів через Xbox Live/XSTS, збереження акаунтів у JSON з оновленням токенів.
- 🎮 **Запуск клієнта** — запуск клієнта з офлайн-нікнеймом (1–16 друкованих ASCII-символів без пробілів) або онлайн-обліковим записом Microsoft; `LaunchOptions` керує купою пам'яті, роздільністю та додатковими аргументами JVM.
- ⚙️ **Надійні завантаження** — паралельні завантаження, перевірка контрольних сум MD5/SHA-1/SHA-256 та розмірів, атомарні переміщення файлів, повторні спроби та ланцюжки перенаправлень лише через HTTPS.

## Встановлення

LiteMC ще не публікується на Maven Central. Координати з `build.gradle.kts`: group `io.github.kotykua`, artifact `litemc`, версія `1.0-SNAPSHOT`.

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

Спочатку встановіть зібраний JAR у локальне сховище:

```bash
mvn install:install-file -Dfile=litemc-1.0-SNAPSHOT.jar -DgroupId=io.github.kotykua \
    -DartifactId=litemc -Dversion=1.0-SNAPSHOT -Dpackaging=jar
```

Потім додайте:

```xml
<dependency>
    <groupId>io.github.kotykua</groupId>
    <artifactId>litemc</artifactId>
    <version>1.0-SNAPSHOT</version>
</dependency>
```

</details>

## Швидкий старт

```java
import io.github.kotykua.litemc.LaunchOptions;
import io.github.kotykua.litemc.MinecraftLauncher;
import io.github.kotykua.litemc.VersionInfo;

import java.nio.file.Path;

public class Main {
    public static void main(String[] args) throws Exception {
        // Загальний кеш: метаданих версій, бібліотек та завантажень використовують між інстансами.
        var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));

        // Встановіть Temurin JDK, необхідний для запуску гри (перший запуск потрібен інтернет).
        Path jdk = launcher.installJdk();

        // Отримайте останній реліз — клієнтні файли ще не завантажуються.
        VersionInfo version = launcher.versionInfo(launcher.versions().latestRelease());

        // Встановіть клієнт у власну ігрову папку з прогресом за кожним файлом.
        var installation = launcher.install(version.id(), Path.of("instances", "vanilla"),
                progress -> System.out.printf("%d/%d %s%n",
                        progress.completed(), progress.total(), progress.file()));

        // Запустіть з офлайн-нікнеймом (1–16 друкованих ASCII-символів без пробілів).
        var options = new LaunchOptions(Path.of(jdk.toString(), "bin", "java"), 2048);
        Process game = installation.launch(options, "Player");

        // Стандартний потік помилок об'єднаний з потоком вводу; читайте його, поки гра працює.
        game.getInputStream().transferTo(System.out);
        System.out.println("Код завершення: " + game.waitFor());
    }
}
```

## Використання

**Модлоадери** — спочатку перелічіть версії, потім встановіть:

```java
import io.github.kotykua.litemc.Loader;

// loaderVersions(Loader.FABRIC, "1.20.1") повертає доступні збірки модлоадера
var fabric = launcher.install(Loader.FABRIC, "1.20.1", "0.16.14",
        Path.of("instances", "fabric"));
Process game = fabric.launch(options, "MyNickname");
```

**OptiFine** — відфільтруйте тестові збірки та встановіть:

```java
var build = launcher.optiFineVersions("1.20.1").stream()
        .filter(version -> !version.isPreview())
        .findFirst()
        .orElseThrow();
var optifine = launcher.installOptiFine(build, Path.of("instances", "optifine"));
```

**Контент з Modrinth** — встановлюється у `mods/`, `resourcepacks/`, `datapacks/`, `shaderpacks/` або `modpacks/`:

```java
List<Path> files = launcher.installModrinth("mod", "sodium", "1.20.1",
        Path.of("instances", "sodium"));
```

**Обліковий запис Microsoft** — вхід через OAuth у браузері, потім запуск онлайн:

```java
var account = launcher.loginMicrosoft("YOUR_CLIENT_ID", progress -> {
    if (progress.stage() == MicrosoftLoginProgress.Stage.BROWSER_URL) {
        System.out.println(progress.url());
    }
});
Process game = installation.launch(options, account);
```

Акаунти зберігаються у `cache/accounts/microsoft/<uuid>.json`, їх можна завантажити через `MicrosoftAccount.load()` та оновити токени через `account.refresh()`.

## Огляд API

Усі класи знаходяться в пакеті `io.github.kotykua.litemc`.

| Клас | Призначення |
|---|---|
| `MinecraftLauncher` | Точка входу: каталог версій, встановлення, модлоадери, OptiFine, Modrinth, встановлення JDK та вхід через Microsoft |
| `Installation` | Підготовлений ванільний/модифікований клієнт у власній ігровій папці — запуск офлайн з нікнеймом або онлайн з обліковим записом Microsoft |
| `LaunchOptions` (+ `LaunchOptions.Resolution`) | Виконуваний файл Java, максимальна купа (MiB), необов'язкова роздільність вікна, додаткові аргументи JVM |
| `VersionInfo` | Ідентифікатор версії, тип та необхідна версія Java (`javaMajorVersion()`) |
| `VersionCatalog` | Каталог версій Mojang: `latestRelease()`, `latestSnapshot()`, `require(id)` |
| `Loader` | Підтримувані модлоадери: `FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER` |
| `OptiFineVersion` | Збірка BMCLAPI: версія Minecraft, тип, патч, ім'я файлу, примітка про Forge; `isPreview()` |
| `ModrinthProject`, `ModrinthVersion`, `ModrinthFile` | Проекти Modrinth та їхні файли версій |
| `MicrosoftAccount`, `MicrosoftLoginProgress` | Вхід MSA/Xbox (OAuth + PKCE), обмін токенів, збереження/завантаження/оновлення; стадії входу |
| `InstallProgress` | Прогрес встановлення за файлом: `completed()`, `total()`, `file()`, `downloaded()` |

Внутрішні класи — `ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `Metadata`, `MavenArtifact`, `JdkCatalog`, `JdkInstaller`, `ModrinthCatalog`, `OptiFineCatalog`, `ThirdPartyInstaller` — внутрішньо обробляють завантаження, маніфести та інсталятори сторонніх розробників.

## Збірка

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew build
```

Потрібен JDK 17+; Gradle 9.8 запускається з обгортки. Тести працюють на JUnit 5, звіти JaCoCo з'являться в `build/reports/jacoco`; зібраний JAR потрапить у `build/libs/`.

## Ліцензія

LiteMC випускається під ліцензією Apache License 2.0 — див. [LICENSE](LICENSE).

<div align="center">
  <p>Підтримується з ☕ <a href="https://github.com/kotykua">kotykua</a></p>
</div>
