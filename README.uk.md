<div align="center">

# LiteMC

**Java-бібліотека для створення лаунчерів Minecraft: Java Edition.**

Встановлюйте ванільні та модовані клієнти в ізольовані ігрові теки й запускайте їх
з офлайн-нікнеймом або акаунтом Microsoft (Xbox) — жодного вбудованого виконуваного
лаунчера, лише невелика бібліотека для *вашого* лаунчера.

<p>
  <a href="https://central.sonatype.com/artifact/io.github.kotykua/litemc"><img src="https://img.shields.io/maven-central/v/io.github.kotykua/litemc?style=for-the-badge&logo=apachemaven&logoColor=white&label=Maven%20Central&color=C71A36" alt="Maven Central"></a>
  <a href="https://javadoc.io/doc/io.github.kotykua/litemc"><img src="https://img.shields.io/badge/Javadoc-latest-5272B4?style=for-the-badge&logo=readthedocs&logoColor=white" alt="Javadoc"></a>
  <img src="https://img.shields.io/badge/Java-17%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white" alt="Java 17+">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-4caf50?style=for-the-badge" alt="Apache 2.0 License"></a>
  <a href="https://github.com/kotykua/litemc"><img src="https://img.shields.io/github/stars/kotykua/litemc?style=for-the-badge&logo=github&color=24292f" alt="GitHub stars"></a>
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
- 🔌 **Мод-лоадери** — Forge, NeoForge, Fabric, Quilt і LiteLoader через їхні офіційні API метаданих та інсталятори.
- 🌫️ **OptiFine** — пошук збірок через BMCLAPI з перевіркою контрольних сум із сервера та валідацією JAR-інсталятора; локальні JAR-інсталятори теж працюють.
- 🧩 **Контент Modrinth** — моди, ресурс-паки, дата-паки, шейдери та модпаки автоматично встановлюються в потрібну ігрову теку.
- ☕ **Керування JDK** — завантаження JDK Eclipse Temurin з Adoptium: конкретної мажорної версії або тієї, якої потребує версія гри.
- 🔐 **Акаунти Microsoft** — вхід через браузер (OAuth 2.0 + PKCE), обмін токенів Xbox Live/XSTS, збереження акаунтів з оновленням токенів.
- 🎮 **Запуск клієнта** — офлайн-нікнейм або онлайн-акаунт; `LaunchOptions` керує розміром купи (heap), роздільністю вікна та додатковими JVM-прапорцями.
- ⚙️ **Надійні завантаження** — 16 паралельних завантажень, перевірка MD5/SHA-1/SHA-256 + розміру, атомарна заміна файлів, повторні спроби, ланцюги перенаправлень лише через HTTPS.

## 📋 Вимоги

| | |
|---|---|
| **Java** | 17+ (для бібліотеки; Java для самої гри забезпечується через `installJdk…()`) |
| **ОС** | Windows, macOS, Linux |
| **Залежності** | [Gson](https://github.com/google/gson) — єдина |
| **Мережа** | потрібна під час першого встановлення; маніфести, метадані та файли надалі кешуються |
| **`tar`** | потрібен на Linux/macOS для розпакування `.tar.gz` архівів JDK |

## 📦 Встановлення

LiteMC доступний у [Maven Central](https://central.sonatype.com/artifact/io.github.kotykua/litemc) — додаткові репозиторії не потрібні.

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
<summary><b>Локальна snapshot-збірка</b></summary>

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
        // Спільний кеш: метадані, бібліотеки та ассети використовуються повторно між інстансами.
        var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));

        // Обираємо останній реліз — поки нічого не завантажується.
        VersionInfo version = launcher.versionInfo(launcher.versions().latestRelease());

        // Встановлюємо саме ту Temurin JDK, якої потребує ця версія Minecraft.
        Path jdk = launcher.installJdkFor(version.id());

        // Встановлюємо клієнт у власну ігрову теку з прогресом по кожному файлу.
        var installation = launcher.install(version.id(), Path.of("instances", "vanilla"),
                progress -> System.out.printf("%d/%d %s%n",
                        progress.completed(), progress.total(), progress.file()));

        // Запуск з офлайн-нікнеймом (1–16 друкованих ASCII-символів, без пробілів).
        var options = new LaunchOptions(jdk.resolve("bin/java"), 2048);
        Process game = installation.launch(options, "Player");

        // stderr об'єднано зі stdout — вичитуйте потік, поки гра працює.
        game.getInputStream().transferTo(System.out);
        System.out.println("Код завершення: " + game.waitFor());
    }
}
```

> 💡 На Windows використовуйте `jdk.resolve("bin/java.exe")`.

## 📖 Використання

### 🔌 Мод-лоадери

```java
import io.github.kotykua.litemc.Loader;

// Доступні збірки, найновіші першими: FORGE, NEOFORGE, FABRIC, QUILT, LITELOADER.
List<String> builds = launcher.loaderVersions(Loader.FABRIC, "1.20.1");

var fabric = launcher.install(Loader.FABRIC, "1.20.1", builds.get(0),
        Path.of("instances", "fabric"));

Process game = fabric.launch(options, "MyNickname");
```

Інсталятори Forge та NeoForge працюють у режимі без GUI (headless) в ізольованій
теці всередині `cache/loaders/`; їхні бібліотеки ніколи не засмічують ванільні.

### 🌫️ OptiFine

```java
// З каталогу BMCLAPI — пропускаємо preview/beta/alpha-збірки:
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

// Версії, сумісні з версією гри:
List<ModrinthVersion> versions = launcher.modrinthVersions("sodium", "1.20.1");

// Встановлення найновішої збірки з release-каналу в ігрову теку:
List<Path> files = launcher.installModrinth("mod", "sodium", "1.20.1",
        Path.of("instances", "sodium"));
// Встановлення модпака (.mrpack). Залежність minecraft модпаку
// повинна відповідати запитаній версії; заявлені лоадери
// встановлюються, а файли модпаку та перезапису (overrides)
// розміщуються в ігрову теку.
ModpackInstallation pack = launcher.installModpack("my-pack", "1.20.1",
        Path.of("instances", "my-pack"));
Installation game = pack.installation();
List<Path> files = pack.files();
```

Архів модпаку зберігається в `cache/modpacks/<versionId>/` і використовується повторно, якщо він уже відповідає.

| Категорія | Тека гри |
|---|---|
| `mod` | `mods/` |
| `resourcepack` | `resourcepacks/` |
| `datapack` | `datapacks/` |
| `shader` | `shaderpacks/` |
| `modpack` | `modpacks/` (or the game directory when a .mrpack is installed)

### 🔐 Акаунти Microsoft

```java
// Інтерактивний вхід через браузер (OAuth 2.0 + PKCE, loopback-перенаправлення).
// clientId = ID вашого застосунку Azure (публічний клієнт).
var account = launcher.loginMicrosoft("YOUR_CLIENT_ID", progress -> {
    if (progress.stage() == MicrosoftLoginProgress.Stage.BROWSER_URL) {
        System.out.println("Відкрийте: " + progress.url());
    }
});

Process game = installation.launch(options, account);
```

Акаунти зберігаються у `cache/accounts/microsoft/<uuid>.json` (права доступу лише
для власника на POSIX). Токени доступу Minecraft діють ~24 години — згодом акаунт
можна відновити й оновити:

```java
var saved = MicrosoftAccount.load(Path.of("launcher-data", "cache",
        "accounts", "microsoft", account.uuid() + ".json"));
var fresh = saved.refresh();   // повертає новий акаунт; старий залишається без змін
fresh.save(Path.of("launcher-data", "cache", "accounts", "microsoft",
        fresh.uuid() + ".json"));
```

### ☕ Керування JDK

```java
Path jdk17 = launcher.installJdk();             // найновіша Temurin 17 (за замовчуванням)
Path jdk21 = launcher.installJdk(21);           // будь-яка мажорна версія
Path auto  = launcher.installJdkFor("1.21.4");  // та, якої потребує ця версія
```

JDK потрапляють у `cache/jdks/temurin-<version>/` і завантажуються лише один раз.

### 🎮 Параметри запуску

```java
var options = new LaunchOptions(
        jdk.resolve("bin/java"),
        4096,                                     // максимальний розмір купи (heap), MiB
        new LaunchOptions.Resolution(1280, 720),  // необов'язковий розмір вікна
        List.of("-XX:+UseZGC"));                  // додаткові JVM-аргументи

Process game = installation.launch(options, account); // або нікнейм
```

Запуск одразу завершується помилкою, якщо вибраний виконуваний файл Java старіший
за мажорну версію, якої потребує гра. Під час кожного запуску нативні бібліотеки
розпаковуються в тимчасову теку, яка автоматично очищується після завершення процесу.

## 🧭 Огляд API

Усі публічні класи розташовані в `io.github.kotykua.litemc`.

| Клас | Призначення |
|---|---|
| `MinecraftLauncher` | Точка входу: каталог версій, встановлення, лоадери, OptiFine, Modrinth, JDK, вхід через Microsoft |
| `Installation` | Підготовлений клієнт у власній ігровій теці — `launch(options, nickname)` або `launch(options, account)` |
| `LaunchOptions` (+ `Resolution`) | Виконуваний файл Java, максимальний heap (MiB), необов'язкова роздільність, додаткові JVM-аргументи |
| `VersionCatalog` | `latestRelease()`, `latestSnapshot()`, `versions()`, `require(id)` |
| `VersionInfo` | ID версії, тип, необхідна мажорна версія Java |
| `Loader` | `FORGE`, `NEOFORGE`, `FABRIC`, `QUILT`, `LITELOADER` |
| `OptiFineVersion` | Опис збірки BMCLAPI; `isPreview()` |
| `ModrinthProject` / `ModrinthVersion` / `ModrinthFile` | Проєкти Modrinth, версії та їхні файли |
| `MicrosoftAccount` / `MicrosoftLoginProgress` | Вхід, `save` / `load` / `refresh`; етапи входу |
| `InstallProgress` | Прогрес по файлах: `completed()`, `total()`, `file()`, `downloaded()` |

Методи введення-виведення кидають `IOException` / `InterruptedException`; невідомі
ID або некоректні аргументи спричиняють `IllegalArgumentException`. Усе інше —
внутрішня логіка завантажень, парсинг метаданих, запуск сторонніх інсталяторів —
має пакетну (package-private) видимість.

### 🗂️ Структура кешу

```
cache/
├── version-manifest-v2.json      # маніфест версій Mojang (офлайн-резерв)
├── versions/<id>/                # JSON версії + JAR клієнта
├── libraries/                    # спільні бібліотеки, структура Maven
├── assets/                       # індекси, об'єкти, віртуальні ассети, конфіги логів
├── natives/                      # розпакування нативних бібліотек на час запуску (автоочищення)
├── metadata/                     # кешовані каталоги лоадерів
├── installers/                   # інсталятори Forge/NeoForge/OptiFine, архіви JDK
├── loaders/                      # згенеровані профілі Forge/NeoForge/OptiFine
├── jdks/temurin-<version>/       # встановлені JDK
└── accounts/microsoft/<uuid>.json
```

## 🔒 Безпека та надійність

- **Завантаження лише через HTTPS** — кожен крок кожного ланцюга перенаправлень повторно перевіряється.
- **Контрольні суми всюди** — MD5 / SHA-1 / SHA-256 плюс розмір файлу, перевіряються *до* того, як файл переміщується на місце; для Maven-артефактів без контрольної суми потрібен довірений супутній файл `.sha1`.
- **Атомарні записи та повторні спроби** — тимчасовий файл → атомарне переміщення, тимчасові збої повторюються з наростаючою затримкою (backoff), 16 паралельних завантажень.
- **Розпакування, захищене від Zip-Slip** — нативні бібліотеки та архіви JDK не можуть вийти за межі цільової теки; шляхи в метаданих перевіряються на обхід (path traversal).
- **OAuth 2.0 + PKCE (S256)** — випадковий `state`, приймач перенаправлень лише на loopback; файли акаунтів мають права `0600` на POSIX.
- **Дружній до офлайну** — кешовані маніфести та каталоги лоадерів використовуються, коли мережа недоступна.

## 🛠️ Збірка з вихідного коду

```bash
git clone https://github.com/kotykua/litemc.git
cd litemc
./gradlew build
```

- Потрібна JDK 17+; Gradle wrapper подбає про сам Gradle.
- Тести виконуються на JUnit Jupiter; звіти покриття JaCoCo зберігаються в `build/reports/jacoco`.
- JAR записується в `build/libs/`.

Публікація релізу (для супровідників, із GPG-підписом у Maven Central):

```bash
./gradlew publish -PreleaseVersion=1.0.5
```

## 📄 Ліцензія

LiteMC поширюється за ліцензією **Apache License 2.0** — повний текст див. у [LICENSE](LICENSE).

> LiteMC не є офіційним продуктом Minecraft і не схвалений та не пов'язаний із Mojang або Microsoft.

<div align="center">

<img src="https://repobeats.axiom.co/api/embed/95bc0df32911aa92932809ef5d6d09cc0f36850f.svg" alt="Зображення аналітики Repobeats">

<sub>Супроводжується з ☕ від <a href="https://github.com/kotykua">kotykua</a></sub>

</div>
