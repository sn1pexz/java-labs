# Лабораторна робота №5

Тема: двосторонній бінарний та синтаксичний інтероп між мовами Java 25 LTS та Kotlin.
Виконав: студент групи ІА-41 Ляшенко Даниїл Олександрович

## Опис

Двошаровий мультимовний модуль аналітики розподілених логів та телеметрії вузлів, що демонструє двосторонній інтероп Java та Kotlin із бінарною сумісністю на рівні байткоду Java 25 (`major version: 69`):

- **Java-модуль (`ua.kpi.comsys.polyglot.java`)**:
  - `package-info.java` - пакетна розмітка JSpecify `@NullMarked`.
  - `LogChunkRequest` та `LogAnalysisReport` - незмінні `record` із компактним конструктором валідації у `LogChunkRequest`.
  - `JavaServerLogRepository` - репозиторій логів із методом `@Nullable String fetchLogChunk(String serverId, int chunkIndex)` (імітація блокуючого I/O 150-250 мс) та `getClusterRegion()`.
- **Kotlin-модуль (`ua.kpi.comsys.polyglot.kotlin`)**:
  - `ServerLogExtensions.kt` - extension-функція `JavaServerLogRepository.clusterBadge()`, яка викликається з Java як статичний метод `ServerLogExtensionsKt.clusterBadge(repo)`.
  - `ServerTelemetryProcessor` - паралельний аналізатор чанків через `coroutineScope` + `async` + `awaitAll()` на `LoomDispatcher` (`Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher()`), з обов'язковою обробкою `@Nullable` (`?: ""`), `@JvmStatic` фабрикою `create(...)`, `@JvmOverloads`, `@Throws(IOException::class)` та асинхронним фасадом `CompletableFuture<LogAnalysisReport>`.
- **Java-клієнт (`ua.kpi.comsys.java.HybridApp`)**:
  - Ініціалізує `JavaServerLogRepository`, викликає Kotlin extension через `ServerLogExtensionsKt`, створює `ServerTelemetryProcessor` через `@JvmStatic` без `.Companion` та викликає `analyzeLogsAsync("srv-node-01")` із параметрами за замовчуванням.

## Варіант

V = N mod 3 = 13 mod 3 = 1
Варіант 1: Аналітика розподілених логів та телеметрії вузлів.

## Структура проєкту

```
lab5/
├── gradle/
│   ├── wrapper/
│   │   ├── gradle-wrapper.jar
│   │   └── gradle-wrapper.properties
│   └── libs.versions.toml
├── src/
│   ├── main/
│   │   ├── java/ua/kpi/comsys/
│   │   │   ├── java/HybridApp.java
│   │   │   └── polyglot/java/
│   │   │       ├── package-info.java
│   │   │       ├── JavaServerLogRepository.java
│   │   │       ├── LogAnalysisReport.java
│   │   │       └── LogChunkRequest.java
│   │   └── kotlin/ua/kpi/comsys/polyglot/kotlin/
│   │       ├── ServerLogExtensions.kt
│   │       └── ServerTelemetryProcessor.kt
│   └── test/java/ua/kpi/comsys/polyglot/
│       └── PolyglotInteropTest.java
├── build.gradle.kts
├── settings.gradle.kts
├── gradlew
├── gradlew.bat
├── .gitignore
└── README.md
```

## Запуск тестів, додатка та перевірка байткоду

Потрібно: Java 25+ (використовується локальний toolchain Java 26 із таргетом байткоду Java 25: `options.release = 25` та `JvmTarget.JVM_25`), Gradle (wrapper включений).

Запуск модульних тестів та збірки:
```
cd lab5
.\gradlew.bat build
```

Запуск Java-клієнта `HybridApp`:
```
cd lab5
.\gradlew.bat run
```

Перевірка версії байткоду (`major version: 69` - Java 25):
```
javap -v build/classes/kotlin/main/ua/kpi/comsys/polyglot/kotlin/*.class | findstr "major version"
```
