# Лабораторна робота №4

Тема: високопродуктивні сервіси на віртуальних потоках (Virtual Threads & Performance Benchmarking).
Виконав: студент групи ІА-41 Ляшенко Даниїл Олександрович

## Опис

Симулятор телеметрії та опитувач IoT-пристроїв. Сервіс приймає `SensorQuery(deviceId, metricType)`, валідує запит, паралельно опитує 3 резервні репліки (`Replica-A`, `Replica-B`, `Replica-C`) із затримкою 100-600 мс, повертає найшвидший `SensorPing` у вигляді `TelemetryReport` (з `traceId` формату `TRACE-IOT-<UUID>`) та негайно скасовує інші 2 підзадачі.
Усі класи знаходяться в пакеті `ua.kpi.comsys.vthreads`.

### Реалізації `NetworkTelemetryAggregator`

| Клас | Підхід |
|---|---|
| `ThreadPoolTelemetryAggregator` | Класична модель на обмеженому пулі платформних потоків `ThreadPoolExecutor` (за замовчуванням 10 потоків, налаштовується через конструктор) з `invokeAny` для автоматичного скасування повільніших реплік |
| `CompletableFutureTelemetryAggregator` | Асинхронна неблокуюча модель на `CompletableFuture` + `ScheduledThreadPoolExecutor` із негайним скасуванням повільніших `CompletableFuture` та стійкістю до часткових збоїв реплік |
| `VirtualThreadsTelemetryAggregator` | Сучасна модель на `Executors.newVirtualThreadPerTaskExecutor()` у `try-with-resources` з `invokeAny` - простий імперативний код без витоків потоків та зависань |

## Варіант

V = N mod 3 = 13 mod 3 = 1
Варіант 1: Симулятор телеметрії та опитувач IoT-пристроїв.

## Результати бенчмаркінгу (`PerformanceBenchmarkMain`)

Параметри прогону: `Warm-up = 1 000` запитів, `Execution = 10 000` паралельних запитів, затримка реплік `100-600 мс`, `ThreadPoolExecutor` на `200` платформних потоків.

| Стратегія | Загальний час (мс) | Throughput (ops/sec) | p50 (мс) | p95 (мс) | p99 (мс) | Peak OS Threads | Heap (MB) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `Virtual Threads` | 660 | 15,148.8 | 202.2 | 414.5 | 496.1 | 21 | 138 |
| `CompletableFuture (Async)` | 606 | 16,490.3 | 204.0 | 420.3 | 495.5 | 33 | 38 |
| `ThreadPoolExecutor (200)` | 30,078 | 332.5 | 14,538.9 | 28,328.2 | 29,582.4 | 221 | 46 |

### Висновки

- **Virtual Threads** та **CompletableFuture (Async)** виконують 10 000 паралельних I/O-запитів приблизно за **0.6-0.7 с** (~**45x** швидше за пул із 200 платформних потоків), а затримки `p50`/`p95`/`p99` відповідають теоретичному мінімуму з трьох реплік `U[100, 600]` без черги очікування.
- **ThreadPoolExecutor (200)** створює **221 потік ОС** (у >10 разів більше, ніж Virtual Threads), але через блокуючий `Thread.sleep` запити накопичуються в черзі (`p99` сягає ~29.6 с).
- **Virtual Threads** дають пропускну здатність рівня неблокуючого `CompletableFuture`, зберігаючи простий читабельний імперативний код (ціною трохи вищого споживання Heap через збереження стеків віртуальних потоків у купі JVM).

## Структура проєкту

```
lab4/
├── gradle/
│   ├── wrapper/
│   │   ├── gradle-wrapper.jar
│   │   └── gradle-wrapper.properties
│   └── libs.versions.toml
├── src/
│   ├── main/java/ua/kpi/comsys/vthreads/
│   │   ├── CompletableFutureTelemetryAggregator.java
│   │   ├── NetworkTelemetryAggregator.java
│   │   ├── PerformanceBenchmarkMain.java
│   │   ├── ReplicaSimulator.java
│   │   ├── SensorPing.java
│   │   ├── SensorQuery.java
│   │   ├── SensorQueryValidator.java
│   │   ├── TelemetryAggregationException.java
│   │   ├── TelemetryReport.java
│   │   ├── ThreadPoolTelemetryAggregator.java
│   │   └── VirtualThreadsTelemetryAggregator.java
│   └── test/java/ua/kpi/comsys/vthreads/
│       └── NetworkTelemetryAggregatorTest.java
├── build.gradle.kts
├── settings.gradle.kts
├── gradlew
├── gradlew.bat
├── .gitignore
└── README.md
```

## Запуск тестів та бенчмарку

Потрібно: Java 25+ (використовується локальний toolchain Java 26, як у `lab3`), Gradle (wrapper включений).

Запуск модульних тестів:
```
cd lab4
.\gradlew.bat test
```

Запуск навантажувального бенчмарку (1 000 warm-up + 10 000 запитів):
```
cd lab4
.\gradlew.bat run
```

За бажанням можна передати аргументи `[poolSize] [warmupRequests] [benchmarkRequests]`, наприклад:
```
.\gradlew.bat run --args="100 1000 10000"
```
