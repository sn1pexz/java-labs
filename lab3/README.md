# Лабораторна робота №3

Тема: опрацювання нескінченних послідовностей даних за допомогою ледачих (lazy) операцій Java Stream API, безпечне керування наявністю значень через `Optional` та створення кастомних проміжних операцій за допомогою Stream Gatherers.
Виконав: студент групи ІА-41 Ляшенко Даниїл Олександрович

## Опис

Сервіс аналітики телеметрії IoT-пристроїв у реальному часі. Модель даних описана через `record SensorMetric(String deviceId, String metricType, double value, Instant timestamp)`, а обробка нескінченних потоків реалізована у класі `TelemetryStreamAnalyzer` із використанням короткого замикання (`findFirst`, `dropWhile`, `limit`), безпечної роботи з `Optional` та кастомного `java.util.stream.Gatherer`.
Усі класи знаходяться в пакеті `ua.kpi.comsys.streams`.

### Методи

| Метод | Опис |
|---|---|
| `findFirstAnomaly(Stream<SensorMetric>, String, double)` | Повертає першу аномальну метрику заданого пристрою з `value > criticalThreshold` через `Optional` |
| `streamActiveMetrics(Stream<SensorMetric>, double, int)` | Пропускає початкові стабільні метрики (`value <= normalThreshold`) через `dropWhile` та повертає до `maxCount` наступних |
| `calculateMovingAverages(Stream<SensorMetric>, String, int, int)` | Використовує кастомний статевий `Gatherer` для обчислення ковзного середнього за останніми `windowSize` значеннями заданого `metricType` з обмеженням до `outputLimit` результатів |

## Варіант

V = N mod 3 = 13 mod 3 = 1
Варіант 1: Телеметрія IoT-пристроїв у реальному часі.

## Структура проєкту

```
lab3/
├── gradle/
│   ├── wrapper/
│   │   ├── gradle-wrapper.jar
│   │   └── gradle-wrapper.properties
│   └── libs.versions.toml
├── src/
│   ├── main/java/ua/kpi/comsys/streams/
│   │   ├── SensorMetric.java
│   │   └── TelemetryStreamAnalyzer.java
│   └── test/java/ua/kpi/comsys/streams/
│       └── TelemetryStreamAnalyzerTest.java
├── build.gradle.kts
├── settings.gradle.kts
├── gradlew
├── gradlew.bat
├── .gitignore
└── README.md
```

## Запуск тестів

Потрібно: Java 26 (інтерфейс `java.util.stream.Gatherer` (JEP 485) став стандартним починаючи з Java 24 і відсутній у Java 21, тому для цієї лабораторної роботи використовується toolchain Java 26), Gradle (wrapper включений).

```
cd lab3
.\gradlew.bat test
```
