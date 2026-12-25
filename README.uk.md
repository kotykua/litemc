<div align="center">

# LiteMC

**Java-бібліотека для створення лаунчерів Minecraft: Java Edition.**

Встановлюйте ванільні клієнти та клієнти з модами в ізольовані ігрові каталоги й запускайте їх
з офлайн-нікнеймом або обліковим записом Microsoft (Xbox) — жодного виконуваного файлу
лаунчера в комплекті, лише невелика бібліотека для *вашого* лаунчера.

<p>
  <a href="https://central.sonatype.com/artifact/io.github.kotykua/litemc"><img src="https://img.shields.io/maven-central/v/io.github.kotykua/litemc?style=for-the-badge&logo=apachemaven&logoColor=white&label=Maven%20Central&color=C71A36" alt="Maven Central"></a>
  <a href="https://javadoc.io/doc/io.github.kotykua/litemc"><img src="https://img.shields.io/badge/Javadoc-latest-5272B4?style=for-the-badge&logo=readthedocs&logoColor=white" alt="Javadoc"></a>
  <img src="https://img.shields.io/badge/Java-17%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white" alt="Java 17+">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-4caf50?style=for-the-badge" alt="Ліцензія Apache 2.0"></a>
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/github/stars/kotykua/litemc?style=for-the-badge&logo=github&color=24292f" alt="Зірки GitHub"></a>
  <a href="https://sonarcloud.io/summary/new_code?id=kotykua_litemc"><img src="https://sonarcloud.io/api/project_badges/measure?project=kotykua_litemc&metric=sqale_rating" alt="Рейтинг підтримуваності"></a>
</p>

<p>
  <a href="#-можливості">Можливості</a> •
  <a href="#-вимоги">Вимоги</a> •
  <a href="#-встановлення">Встановлення</a> •
  <a href="#-швидкий-старт">Швидкий старт</a> •
  <a href="#-використання">Використання</a> •
  <a href="#-огляд-api">API</a> •
  <a href="#-безпека-та-надійність">Безпека</a> •
  <a href="#-збірка-з-вихідного-коду">Збірка</a> •
  <a href="#-ліцензія">Ліцензія</a>
</p>

</div>

---

## ✨ Можливості

- 📦 **Ванільні клієнти** — встановлення будь-якої версії з маніфесту Mojang (release, snapshot, old_beta, old_alpha) із перевіркою завантажень за SHA-1.
- 🔌 **Завантажувачі модів** — Forge, NeoForge, Fabric, Quilt і LiteLoader через їхні офіційні API метаданих та інсталятори.
- 🌫️ **OptiFine** — пошук збірок через BMCLAPI з перевіркою контрольних сум сервера та валідацією JAR-інсталятора; локальні JAR-інсталятори теж підтримуються.
- 🧩 **Контент Modrinth** — моди, ресурспаки, датапаки, шейдери та модпаки автоматично встановлюються в потрібну теку гри.
- 🧩 **Контент CurseForge** — моди, модпаки, ресурспаки, шейдери, світи та датапаки автоматично встановлюються в потрібну теку гри.
- ☕ **Керування JDK** — завантаження Eclipse Temurin JDK з Adoptium: конкретної мажорної версії або тієї, якої потребує версія гри.
- 🔐 **Облікові записи Microsoft** — вхід через браузер (OAuth 2.0 + PKCE), обмін токенів Xbox Live/XSTS, збережені облікові записи з оновленням токенів.
- 🎮 **Запуск клієнта** — офлайн-нікнейм або онлайн-обліковий запис; `LaunchOptions` керує розміром heap, роздільністю вікна та додатковими JVM-прапорцями.
- ⚙️ **Надійні завантаження** — 16 паралельних завантажень, перевірка MD5/SHA-1/SHA-256 + розміру, атомарна заміна файлів, повторні спроби, ланцюжки перенаправлень лише через HTTPS.

## 📋 Вимоги

| | |
|---|---|
| **Java** | 17+ (для бібліотеки; Java для самої гри встановлюється через `installJdk…()`) |
| **ОС** | Windows, macOS, Linux |
| **Залежності** | [Gson](https://github.com/google/gson) — єдина |
| **Мережа** | потрібна під час першого встановлення; маніфести, метадані та файли надалі кешуються |
| **`tar`** | потрібен на Linux/macOS для розпакування JDK-архівів `.tar.gz` |

## 📦 Встановлення

LiteMC є на [Maven Central](https://central.sonatype.com/artifact/io.github.kotykua/litemc) — додаткові репозиторії не потрібні.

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
<summary><b>Локальна збірка snapshot</b></summary>

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew publishToMavenLocal
```

Потім додайте `mavenLocal()` до своїх репозиторіїв і підключіть залежність `io.github.kotykua:litemc:1.0-SNAPSHOT`.
</details>

## 🚀 Швидкий старт

```java
import io.github.kotykua.litemc.LaunchOptions;
import io.github.kotykua.litemc.MinecraftLauncher;
import io.github.kotykua.litemc.VersionInfo;

import java.nio.file.Path;

public class Main {
    public static void main(String[] args) throws Exception {
        // Спільний кеш: метадані, бібліотеки та ассети повторно використовуються між інстансами.
        var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));

        // Обираємо найновіший реліз — поки нічого не завантажується.
        VersionInfo version = launcher.versionInfo(launcher.versions().latestRelease());

        // Встановлюємо саме той Temurin JDK, якого потребує ця версія Minecraft.
        Path jdk = launcher.installJdkFor(version.id());

        // Встановлюємо клієнт у власний ігровий каталог, із прогресом по кожному файлу.
        var installation = launcher.install(version.id(), Path.of("instances", "vanilla"),
                progress -> System.out.printf("%d/%d %s%n",
                        progress.completed(), progress.total(), progress.file()));

        // Запуск з офлайн-нікнеймом (1–16 друкованих ASCII-символів, без пробілів).
        var options = new LaunchOptions(jdk.resolve("bin/java"), 2048);
        Process game = installation.launch(options, "Player");

        // stderr об'єднано зі stdout — вичитуйте його, поки гра працює.
        game.getInputStream().transferTo(System.out);
        System.out.println("Код завершення: " + game.waitFor());
    }
}
```

> 💡 На Windows використовуйте `jdk.resolve("bin/java.exe")`.

## 📖 Використання

### 🔌 Завантажувачі модів

```java
import io.github.kotykua.litemc.Loader;

// Доступні збірки, від найновіших: FORGE, NEOFORGE, FABRIC, QUILT, LITELOADER.
List<String> builds = launcher.loaderVersions(Loader.FABRIC, "1.20.1");

var fabric = launcher.install(Loader.FABRIC, "1.20.1", builds.get(0),
        Path.of("instances", "fabric"));

Process game = fabric.launch(options, "MyNickname");
```

Інсталятори Forge та NeoForge виконуються в headless-режимі в ізольованому каталозі в
`cache/loaders/`; їхні бібліотеки ніколи не засмічують ванільні.

### 🌫️ OptiFine

```java
// З каталогу BMCLAPI — пропускаємо збірки preview/beta/alpha:
var build = launcher.optiFineVersions("1.20.1").stream()
        .filter(v -> !v.isPreview())
        .findFirst()
        .orElseThrow();
var optifine = launcher.installOptiFine(build, Path.of("instances", "optifine"));

// …або з локально завантаженого JAR-інсталятора:
var local = launcher.installOptiFine("1.20.1",
        Path.of("downloads", "optifine-installer.jar"),
        Path.of("instances", "optifine"));
```

### 🧩 Контент Modrinth

```java
// Перегляд проєктів певної категорії:
List<ModrinthProject> mods = launcher.modrinthProjects("mod");

// Перегляд версій, сумісних із версією гри:
List<ModrinthVersion> versions = launcher.modrinthVersions("sodium", "1.20.1");

// Встановлення найновішої збірки каналу release в ігровий каталог:
List<Path> files = launcher.installModrinth("mod", "sodium", "1.20.1",
        Path.of("instances", "sodium"));
// Встановлення модпаку (.mrpack). Залежність minecraft паку має
// збігатися із запитаною версією; оголошені завантажувачі встановлюються,
// а клієнтські файли та overrides паку розгортаються
// в ігровий каталог.
ModpackInstallation pack = launcher.installModpack("my-pack", "1.20.1",
        Path.of("instances", "my-pack"));
Installation game = pack.installation();
List<Path> files = pack.files();
```

Архів паку кешується в `cache/modpacks/<versionId>/` і використовується повторно, якщо вже відповідає.

| Категорія | Тека гри |
|---|---|
| `mod` | `mods/` |
| `resourcepack` | `resourcepacks/` |
| `datapack` | `datapacks/` |
| `shader` | `shaderpacks/` |
| `modpack` | `modpacks/` (або ігровий каталог, коли встановлюється .mrpack) |

### 🧩 Контент CurseForge

CurseForge потребує API-ключ з [console.curseforge.com](https://console.curseforge.com/):

```java
// Другий аргумент конструктора — API-ключ CurseForge.
var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"), "YOUR_CURSEFORGE_API_KEY");

// Перегляд проєктів певного класу:
List<CurseForgeProject> mods = launcher.curseForgeProjects("mod");

// Перегляд файлів, сумісних із версією гри:
List<CurseForgeFile> files = launcher.curseForgeFiles("mod", "jei", "1.20.1");

// Встановлення файлів у теку відповідного класу в ігровому каталозі:
List<Path> installed = launcher.installCurseForge("mod", "jei", "1.20.1",
        Path.of("instances", "jei"));
```

| Клас | Тека гри |
|---|---|
| `mod` | `mods/` |
| `modpack` | `modpacks/` |
| `resourcepack` | `resourcepacks/` |
| `shader` | `shaderpacks/` |
| `world` | `worlds/` |
| `datapack` | `datapacks/` |

Файли перевіряються за контрольними сумами SHA-1 (або MD5, якщо SHA-1 відсутня); серверні паки та файли,
що не підтримують запитану версію гри, пропускаються.

### 🔐 Облікові записи Microsoft

```java
// Інтерактивний вхід через браузер (OAuth 2.0 + PKCE, loopback-перенаправлення).
// clientId = ідентифікатор вашого застосунку Azure (публічного клієнта).
var account = launcher.loginMicrosoft("YOUR_CLIENT_ID", progress -> {
    if (progress.stage() == MicrosoftLoginProgress.Stage.BROWSER_URL) {
        System.out.println("Відкрийте: " + progress.url());
    }
});

Process game = installation.launch(options, account);
```

Облікові записи зберігаються в `cache/accounts/microsoft/<uuid>.json` (на POSIX — права доступу
лише для власника). Токени доступу Minecraft діють ~24 години — згодом їх можна відновити й оновити:

```java
var saved = MicrosoftAccount.load(Path.of("launcher-data", "cache",
        "accounts", "microsoft", account.uuid() + ".json"));
var fresh = saved.refresh();   // повертає новий обліковий запис; старий не змінюється
fresh.save(Path.of("launcher-data", "cache", "accounts", "microsoft",
        fresh.uuid() + ".json"));
```

### ☕ Керування JDK

```java
Path jdk17 = launcher.installJdk();             // найновіший Temurin 17 (типово)
Path jdk21 = launcher.installJdk(21);           // будь-яка мажорна версія
Path auto  = launcher.installJdkFor("1.21.4");  // та, якої потребує ця версія
```

JDK розміщуються в `cache/jdks/temurin-<version>/` і завантажуються лише один раз.

### 🎮 Параметри запуску

```java
var options = new LaunchOptions(
        jdk.resolve("bin/java"),
        4096,                                     // максимальний heap, МіБ
        new LaunchOptions.Resolution(1280, 720),  // необов'язковий розмір вікна
        List.of("-XX:+UseZGC"));                  // додаткові аргументи JVM

Process game = installation.launch(options, account); // або нікнейм
```

Запуск одразу переривається, якщо вибраний виконуваний файл Java старіший за мажорну
версію, якої потребує гра. Під час кожного запуску нативні бібліотеки розпаковуються в тимчасовий
каталог, який автоматично очищується після завершення процесу.

## 🧭 Огляд API

Усі публічні класи розташовані в `io.github.kotykua.litemc`.

| Клас | Призначення |
|---|---|
| `MinecraftLauncher` | Точка входу: каталог версій, встановлення, завантажувачі, OptiFine, Modrinth, CurseForge, JDK, вхід через Microsoft |
| `Installation` | Підготовлений клієнт у власному ігровому каталозі — `launch(options, nickname)` або `launch(options, account)` |
| `LaunchOptions` (+ `Resolution`) | Виконуваний файл Java, максимальний heap (МіБ), необов'язкова роздільність, додаткові аргументи JVM |
| `VersionCatalog` | `latestRelease()`, `latestSnapshot()`, `versions()`, `require(id)` |
| `VersionInfo` | Ідентифікатор версії, тип, необхідна мажорна версія Java |
| `Loader` | `FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER` |
| `OptiFineVersion` | Дескриптор збірки BMCLAPI; `isPreview()` |
| `ModrinthProject` / `ModrinthVersion` / `ModrinthFile` | Проєкти, версії та їхні файли Modrinth |
| `CurseForgeProject` / `CurseForgeFile` | Проєкти CurseForge та їхні завантажувані файли |
| `MicrosoftAccount` / `MicrosoftLoginProgress` | Вхід, `save` / `load` / `refresh`; етапи входу |
| `InstallProgress` | Прогрес по кожному файлу: `completed()`, `total()`, `file()`, `downloaded()` |

Методи введення-виведення кидають `IOException` / `InterruptedException`; невідомі ідентифікатори
або некоректні аргументи спричиняють `IllegalArgumentException`. Усе інше — внутрішня механіка
завантажень, розбір метаданих, засоби запуску сторонніх інсталяторів — має видимість package-private.

### 🗂️ Структура кешу

```
cache/
├── version-manifest-v2.json      # маніфест версій Mojang (офлайн-резерв)
├── versions/<id>/                # JSON версії + клієнтський JAR
├── libraries/                    # спільні бібліотеки, структура Maven
├── assets/                       # індекси, об'єкти, віртуальні ассети, конфігурації логів
├── natives/                      # розпакування нативних бібліотек для запуску (автоочищення)
├── metadata/                     # кешовані каталоги завантажувачів
├── installers/                   # інсталятори Forge/NeoForge/OptiFine, архіви JDK
├── loaders/                      # згенеровані профілі Forge/NeoForge/OptiFine
├── jdks/temurin-<version>/       # встановлені JDK
└── accounts/microsoft/<uuid>.json
```

## 🔒 Безпека та надійність

- **Завантаження лише через HTTPS** — кожен крок кожного ланцюжка перенаправлень перевіряється повторно.
- **Контрольні суми всюди** — MD5 / SHA-1 / SHA-256 плюс розмір файлу, перевіряються *до* переміщення файлу на місце; Maven-артефакти без контрольної суми потребують довіреного супутнього файлу `.sha1`.
- **Атомарні записи та повторні спроби** — тимчасовий файл → атомарне переміщення, тимчасові збої повторюються з наростаючою затримкою, 16 паралельних завантажень.
- **Розпакування, безпечне щодо Zip-Slip** — нативні бібліотеки та архіви JDK не можуть вийти за межі цільового каталогу; шляхи в метаданих перевіряються на обхід каталогів.
- **OAuth 2.0 + PKCE (S256)** — випадковий `state`, приймач перенаправлень лише на loopback; файли облікових записів мають права `0600` на POSIX.
- **Дружній до офлайну** — кешовані маніфести та каталоги завантажувачів використовуються, коли мережа недоступна.

## 🛠️ Збірка з вихідного коду

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew build
```

- Потрібен JDK 17+; Gradle wrapper сам подбає про Gradle.
- Тести виконуються на JUnit Jupiter; звіти покриття JaCoCo зберігаються в `build/reports/jacoco`.
- JAR записується в `build/libs/`.

Публікація релізу (для супроводжувачів, з GPG-підписом, у Maven Central):

```bash
./gradlew publish -PreleaseVersion=1.0.5
```

## 📄 Ліцензія

LiteMC поширюється за **ліцензією Apache License 2.0** — повний текст див. у [LICENSE](LICENSE).

> LiteMC не є офіційним продуктом Minecraft і не схвалений Mojang чи Microsoft та не пов'язаний з ними.

<div align="center">

<img src="https://repobeats.axiom.co/api/embed/95bc0df32911aa92932809ef5d6d09cc0f36850f.svg" alt="Зображення аналітики Repobeats">

<sub>Підтримується з ☕ — <a href="https://github.com/kotykua">kotykua</a></sub>

</div>
