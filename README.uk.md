<div align="center">

# LiteMC

**Java-бібліотека для лаунчерів Minecraft: Java Edition.** Встановлює ванільні та модові клієнти в ізольовані ігрові директорії та запускає їх з нікнеймом або обліковим записом Microsoft (Xbox).

<p align="center">
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/badge/Java-17%2B-007396?logo=java&logoColor=white&style=for-the-badge" alt="Java 17+"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-4caf50?style=for-the-badge" alt="Ліцензія Apache 2.0"></a>
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/badge/GitHub-kotykua%2Flitemc-24292f?logo=github&logoColor=white&style=for-the-badge" alt="Репозиторій GitHub"></a>
</p>

<p align="center">

  [Можливості](#можливості) • [Встановлення](#встановлення) • [Швидкий старт](#швидкий-старт) • [Використання](#використання) • [Огляд API](#огляд-api) • [Збірка](#збірка) • [Ліцензія](#ліцензія)

</p>


</div>

LiteMC — це невелика Java-бібліотека з мінімумом залежностей для лаунчерів Minecraft: Java Edition. Вона встановлює ванільні та модові клієнти в ізольовані ігрові директорії та запускає їх з офлайн-нікнеймом або обліковим записом Microsoft (Xbox/MSA) — жодного вбудованого виконуваного файлу лаунчера, лише бібліотека для вашого лаунчера.

## Можливості

- 📦 **Ванільні клієнти** — встановлення версій Minecraft Java Edition з маніфесту версій Mojang (release, snapshot, old_beta, old_alpha) із перевіркою завантажень за SHA-1.
- 🔌 **Мод-лоадери** — Forge, NeoForge, Fabric, Quilt і LiteLoader через їхні офіційні API метаданих та інсталятори.
- 🌫️ **OptiFine** — пошук збірок через BMCLAPI з перевіркою SHA-1, яку надає сервер, та валідацією JAR-інсталятора; підтримуються локальні JAR-інсталятори.
- 🧩 **Контент Modrinth** — встановлення модів, ресурспаків, датапаків, шейдерів і модпаків у відповідні папки ігрової директорії.
- ☕ **Встановлення JDK** — завантаження Eclipse Temurin JDK з Adoptium API для поточної платформи (`installJdk()`, `installJdkFor(version)`).
- 🔐 **Облікові записи Microsoft** — інтерактивний вхід MSA/Xbox у браузері (OAuth 2.0 + PKCE), обмін токенів через Xbox Live/XSTS, збережені JSON-акаунти з оновленням токенів.
- 🎮 **Запуск клієнта** — запуск з офлайн-нікнеймом (1–16 друкованих ASCII-символів, без пробілів) або онлайн-акаунтом Microsoft; `LaunchOptions` керує розміром купи (heap), роздільною здатністю вікна та додатковими JVM-аргументами. Обраний виконуваний файл Java має бути не старшим за мажорну версію, яку вимагає версія гри.
- ⚙️ **Надійні завантаження** — паралельні завантаження, перевірка контрольних сум MD5/SHA-1/SHA-256 та розміру файлів, атомарні переміщення файлів, повторні спроби та ланцюги редиректів лише через HTTPS.

## Встановлення

LiteMC опубліковано в Maven Central. Координати з `build.gradle.kts`: група `io.github.kotykua`, артефакт `litemc` (версія береться з Gradle-властивості `releaseVersion`). Опублікований артефакт: <https://central.sonatype.com/artifact/io.github.kotykua/litemc>.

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

Спочатку встановіть зібраний JAR у локальний репозиторій:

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
        // Спільний кеш: метадані версій, бібліотеки та завантаження повторно використовуються між інстансами.
        var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));

        // Встановлюємо Temurin JDK, потрібний для запуску гри (перший запуск потребує інтернету).
        Path jdk = launcher.installJdk();

        // Отримуємо останній реліз — файли клієнта ще не завантажуються.
        VersionInfo version = launcher.versionInfo(launcher.versions().latestRelease());

        // Встановлюємо клієнт у власну ігрову директорію з прогресом для кожного файлу.
        var installation = launcher.install(version.id(), Path.of("instances", "vanilla"),
                progress -> System.out.printf("%d/%d %s%n",
                        progress.completed(), progress.total(), progress.file()));

        // Запускаємо з офлайн-нікнеймом (1–16 друкованих ASCII-символів, без пробілів).
        var options = new LaunchOptions(Path.of(jdk.toString(), "bin", "java"), 2048);
        Process game = installation.launch(options, "Player");

        // Стандартний потік помилок об'єднано з вхідним потоком; вичитуйте його, поки гра працює.
        game.getInputStream().transferTo(System.out);
        System.out.println("Код завершення: " + game.waitFor());
    }
}
```

## Використання

**Мод-лоадери** — спочатку отримайте список версій, потім встановіть:

```java
import io.github.kotykua.litemc.Loader;

// loaderVersions(Loader.FABRIC, "1.20.1") повертає список доступних збірок лоадера
var fabric = launcher.install(Loader.FABRIC, "1.20.1", "0.16.14",
        Path.of("instances", "fabric"));
Process game = fabric.launch(options, "MyNickname");
```

**OptiFine** — відфільтруйте preview-збірки та встановіть:

```java
var build = launcher.optiFineVersions("1.20.1").stream()
        .filter(version -> !version.isPreview())
        .findFirst()
        .orElseThrow();
var optifine = launcher.installOptiFine(build, Path.of("instances", "optifine"));
```

**Контент Modrinth** — встановлюється в `mods/`, `resourcepacks/`, `datapacks/`, `shaderpacks/` або `modpacks/`:

```java
List<Path> files = launcher.installModrinth("mod", "sodium", "1.20.1",
        Path.of("instances", "sodium"));
```

**Обліковий запис Microsoft** — OAuth-вхід через браузер, потім онлайн-запуск:

```java
var account = launcher.loginMicrosoft("YOUR_CLIENT_ID", progress -> {
    if (progress.stage() == MicrosoftLoginProgress.Stage.BROWSER_URL) {
        System.out.println(progress.url());
    }
});
Process game = installation.launch(options, account);
```

Акаунти зберігаються в `cache/accounts/microsoft/<uuid>.json`, їх можна завантажити через `MicrosoftAccount.load()` та оновити через `account.refresh()`.

## Огляд API

Усі класи розташовані в пакеті `io.github.kotykua.litemc`.

| Клас | Призначення |
|---|---|
| `MinecraftLauncher` | Точка входу: каталог версій, встановлення, лоадери, OptiFine, Modrinth, встановлення JDK і вхід через Microsoft |
| `Installation` | Підготовлений ванільний/модовий клієнт у власній ігровій директорії — запуск офлайн з нікнеймом або онлайн з акаунтом Microsoft |
| `LaunchOptions` (+ `LaunchOptions.Resolution`) | Виконуваний файл Java, максимальний розмір купи (MiB), опційна роздільна здатність вікна, додаткові JVM-аргументи |
| `VersionInfo` | ID версії, тип і потрібна мажорна версія Java (`javaMajorVersion()`) |
| `VersionCatalog` | Каталог версій Mojang: `latestRelease()`, `latestSnapshot()`, `require(id)` |
| `Loader` | Підтримувані лоадери: `FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER` |
| `OptiFineVersion` | Збірка BMCLAPI: версія MC, тип, патч, ім'я файлу, примітка щодо Forge; `isPreview()` |
| `ModrinthProject`, `ModrinthVersion`, `ModrinthFile` | Проєкти Modrinth та файли їхніх версій |
| `MicrosoftAccount`, `MicrosoftLoginProgress` | Вхід MSA/Xbox (OAuth + PKCE), обмін токенів, збереження/завантаження/оновлення; етапи входу |
| `InstallProgress` | Прогрес встановлення по файлах: `completed()`, `total()`, `file()`, `downloaded()` |

Внутрішні класи — `ArtifactStore`, `Installer`, `LoaderCatalog`, `LoaderProfiles`, `Metadata`, `MavenArtifact`, `JdkCatalog`, `JdkInstaller`, `ModrinthCatalog`, `OptiFineCatalog`, `ThirdPartyInstaller` — всередині бібліотеки відповідають за завантаження, маніфести та сторонні інсталятори.

## Збірка

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew build
```

Потрібен JDK 17+; Gradle 9.8 запускається через wrapper. Тести виконуються на JUnit 5, звіти JaCoCo з'являються в `build/reports/jacoco`; зібраний JAR потрапляє в `build/libs/`.

## Ліцензія

LiteMC випускається під ліцензією Apache License 2.0 — див. [LICENSE](LICENSE).

<div align="center">
  <p>Підтримується з ☕ від <a href="https://github.com/kotykua">kotykua</a></p>
</div>
