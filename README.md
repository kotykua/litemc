# LiteMC

LiteMC — Java-бібліотека для лаунчерів Minecraft Java Edition. Вона встановлює ванільні й модифіковані клієнти та запускає їх за нікнеймом з окремими ігровими папками. Бібліотека працює на Java 17+. Потрібну для гри версію Java показує `Installation.version().javaMajorVersion()`.

## Підключення до Gradle

Для сусідніх проєктів цей рядок можна додати у `settings.gradle.kts` лаунчера.

```kotlin
includeBuild("../litemc")
```

Залежність для `build.gradle.kts` лаунчера.

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.kotykua:litemc:1.0-SNAPSHOT")
}
```

Також можна виконати `./gradlew publishToMavenLocal` у LiteMC і додати `mavenLocal()` у репозиторії лаунчера.

## Встановлення та запуск за нікнеймом

Перший аргумент прикладу — шлях до `java` або `java.exe` потрібної версії. Другий аргумент — нікнейм гравця. Метод `versionInfo()` повертає вимоги до Java ще до завантаження клієнта.

```java
import io.github.kotykua.litemc.LaunchOptions;
import io.github.kotykua.litemc.MinecraftLauncher;

import java.nio.file.Path;

public class Main {
    public static void main(String[] args) throws Exception {
        var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));
        var catalog = launcher.versions();
        var version = launcher.versionInfo(catalog.latestRelease());

        if (args.length != 2) {
            System.out.printf("Передай шлях до Java та нікнейм. Minecraft %s потребує Java %d.%n",
                    version.id(), version.javaMajorVersion());
            return;
        }

        var installation = launcher.install(version.id(), Path.of("instances", "vanilla"), progress -> {
            if (progress.completed() % 100 == 0 || progress.completed() == progress.total()) {
                System.out.printf("Файли: %d/%d%n", progress.completed(), progress.total());
            }
        });

        var options = new LaunchOptions(Path.of(args[0]), 2048);
        var game = installation.launch(options, args[1]);
        try (var output = game.getInputStream()) {
            output.transferTo(System.out);
        }
        System.out.println("Код завершення Minecraft: " + game.waitFor());
    }
}
```

`launch(options, playerName)` запускає звичайну гру з локальним профілем. Нікнейм може містити від 1 до 16 видимих ASCII-символів без пробілів. Використовуй той самий нікнейм із тим самим регістром, щоб зберегти UUID гравця. Для першого встановлення версії потрібен інтернет. Після завантаження файлів в одиночний світ можна зайти без мережі.

## Модлоадери та клієнти

| Компонент | Встановлення |
| --- | --- |
| Forge, NeoForge | LiteMC завантажує офіційний інсталятор і готує профіль клієнта в окремій папці кешу. |
| Fabric, Quilt | LiteMC завантажує профіль через офіційний API й додає бібліотеки до вибраної версії Minecraft. |
| LiteLoader | LiteMC бере збірку для історичної версії Minecraft з каталогу LiteLoader. Для Minecraft 1.12.2 потрібна Java 8, а на Linux з X11 клієнт LWJGL 2 викликає `xrandr`. |
| OptiFine | LiteMC завантажує інсталятор через BMCLAPI й готує окремий профіль. Також можна передати локальний JAR. [Документація BMCLAPI](https://bmclapidoc.bangbang93.com/) |

Приклад з Fabric. Перед вибором збірки можна показати користувачеві результат `loaderVersions(Loader.FABRIC, "1.20.1")`.

```java
import io.github.kotykua.litemc.Loader;

var fabric = launcher.install(Loader.FABRIC, "1.20.1", "0.16.14", Path.of("instances", "fabric"));
var game = fabric.launch(options, "MyNickname");
```

Для Forge, NeoForge, Quilt і LiteLoader використовуй той самий метод з відповідним значенням `Loader` і версією з `loaderVersions()`. Моди для конкретного інстансу можна покласти в його папку `mods`. Створюй окрему ігрову папку для кожного набору модів.

Для OptiFine метод `optiFineVersions()` повертає всі збірки з BMCLAPI, а `optiFineVersions("1.20.1")` — збірки для конкретної версії Minecraft. Через `isPreview()` можна відфільтрувати тестові збірки. Поле `forge()` передає опис сумісності з каталогу.

```java
var version = launcher.optiFineVersions("1.20.1").stream()
        .filter(build -> build.type().equals("HD_U") && build.patch().equals("I6"))
        .findFirst()
        .orElseThrow();
var optiFine = launcher.installOptiFine(version, Path.of("instances", "optifine"));
var game = optiFine.launch(options, "MyNickname");
```

Завантажений JAR зберігається в кеші. Під час завантаження LiteMC перевіряє структуру інсталятора й контрольну суму, якщо її надає сервер. Зміни в кешованому JAR виявляються за локальною SHA-256. Для локальної копії викликай `installOptiFine(minecraftVersion, installerJar, gameDirectory)`.

## Моди та контент з Modrinth

LiteMC може читати проєкти з [Modrinth](https://modrinth.com) і завантажувати їхні збірки для певної версії Minecraft.

- `modrinthProjects(category)` повертає проєкти категорії: `mod`, `resourcepack`, `datapack`, `shader`, `modpack`.
- `modrinthVersions(projectSlug, minecraftVersion)` повертає збірки проєкта, що підтримують конкретну версію Minecraft.
- `installModrinth(category, projectSlug, minecraftVersion, gameDirectory[, listener])` завантажує останню release-збірку у відповідну папку: `mods`, `resourcepacks`, `datapacks`, `shaderpacks`, `modpacks`.

```java
var sodium = launcher.modrinthVersions("sodium", "1.20.1").stream()
        .filter(version -> version.versionType().equals("release"))
        .findFirst().orElseThrow();
var files = launcher.installModrinth("mod", "sodium", "1.20.1", Path.of("instances", "sodium"));
```

## Робота з API

- `versions()` оновлює каталог релізів, снапшотів та історичних версій. Якщо Mojang недоступний, бібліотека читає попередньо збережений каталог.
- `install()` завантажує JAR клієнта, бібліотеки, ресурси та конфігурацію логування. Під час повторного виклику LiteMC перевіряє контрольні суми й розміри, якщо джерело їх надає, та повторно використовує файли з кешу.
- `InstallProgress` відображає перевірені й завантажені файли. Callback викликається в потоці, який викликав `install()`. У GUI виконуй мережеві виклики в робочому потоці.
- `LaunchOptions` приймає шлях до Java, ліміт пам’яті в MiB, роздільність та додаткові JVM-аргументи. Архітектура Java гри має збігатися з архітектурою Java лаунчера.
- `launch()` повертає `Process` одразу після старту. Читай об’єднані stdout і stderr, поки гра працює, і використовуй `onExit()` або `waitFor()` для відстеження завершення.

## Мікрософтові акаунти

LiteMC підтримує вхід через Microsoft (Xbox / MSA) обліковий запис і запуск клієнта в режимі онлайн-авторизації:

```java
var launcher = new MinecraftLauncher(Path.of("launcher-data", "cache"));
MicrosoftAccount account = launcher.loginMicrosoft("e41fdd9e-3e23-4102-8e89-4a7bf8493f22", progress -> {
    if (progress.stage() == MicrosoftLoginProgress.Stage.BROWSER_URL) {
        // Відкрийте progress.url() у браузері (бібліотека спробує відкрити сама)
        System.out.println(progress.url());
    }
});
Installation installation = launcher.install("1.20.1", Path.of("instances", "my-game"));
Process game = installation.launch(new LaunchOptions(javaPath, 2048), account);
```

Потрібно зареєструвати додаток у [Azure AD](https://portal.azure.com/#/create/Microsoft.Identity.Splash) типу „Mobile and desktop applications“ без клієнт-секрета з дозволами `XboxLive.signin` та `offline_access`; `clientId` — ідентифікатор цього додатка. У меню Authentication (Preview) → Settings увімкніть „Allow public client flows“ і збережіть. Після цього відправте Application (client) ID на схвалення у Mojang за формою [AppID Review](https://aka.ms/mce-reviewappid) (Potребується Tenant ID, контактний e-mail та обґрунтування; розгляд подається тижнями). Без цієї схвалення Minecraft Services відхилить вхід з помилкою „Invalid app registration”. Під час першого входу браузер запитає згоду на доступ до послуг Xbox Live та Minecraft. Аккаунт зберігається у `cache/accounts/microsoft/<uuid>.json`, його можна завантажити `MicrosoftAccount.load()` та оновити токени `account.refresh()`.

Запуск за локальним нікнеймом без облікового запису працює як раніше: `installation.launch(options, "Player")`.

Команда збирає бібліотеку й запускає тести.

```bash
./gradlew build
```

Готовий JAR і JAR з вихідним кодом з’являться в `build/libs/`.
