# Зависимости CompletableFuture в HQL

Откройте HPROF, желательно со снимком живых объектов HotSpot.
В интерактивном CLI вводите каждый запрос одной строкой.

```sh
./gradlew :hqcli:installDist
./hqcli/build/install/hqcli/bin/hqcli /path/to/heap.hprof
```

Сначала найдите незавершённые вычисления с известной операцией.

```sql
SELECT id, state, producer_status FROM futures WHERE producer_status = 'OBSERVED' LIMIT 20
```

Подставьте полученный ID вместо `e5` в оба запроса.
ID записываются шестнадцатеричными цифрами в нижнем регистре без `0x` и действуют только внутри одного снимка.

```sql
SELECT * FROM future_dependencies WHERE target_id = 'e5'
SELECT id, readiness_condition, analysis_status FROM futures WHERE id = 'e5'
```

Для `p = a.applyToEither(b, f)` и `r = p.thenCombine(c, g)` возможный ответ для r выглядит так.

```text
id | readiness_condition | analysis_status
e5 | (a1 OR b2) AND c3   | WAITING
```

Когда p успешно завершится, останется условие `c3`, если c ещё ожидается.
Формула описывает входы видимых стадий при успешной работе обработчиков без внешнего завершения.
Она не доказывает зависание и не предсказывает, когда исполнитель запустит задачу.

## Таблицы

`futures` содержит точные экземпляры `java.util.concurrent.CompletableFuture` без подклассов.
По умолчанию видны `id`, `state` и `producer_status`.
Возможные состояния — `PENDING`, `SUCCESS` (включая успешный null), `FAILED`, `CANCELLED`, `UNKNOWN`.

`future_dependencies` показывает по одной строке на целую поддерживаемую запись с незавершённой целью.
В ней есть ID записи `operation_id`, цель `target_id`, правило `operation` и входы `source_id`, `second_id`.
Второй вход у `ONE` равен NULL.
Для фильтра по нему подходит `WHERE coalesce(second_id, '') = 'b2'`.

| Запись OpenJDK | Правило | Условие |
|---|---|---|
| UniApply | ONE | Первый вход |
| BiApply | BOTH | Оба входа |
| OrApply | EITHER | Любой вход |

Эти правила описывают сохранившиеся записи, включая асинхронные варианты.
Например, при заранее готовом входе `applyToEitherAsync` может оставить только `UniApply`.
Служебные ссылки могут быть очищены, а в снимке с недостижимыми объектами могут остаться устаревшие записи.

## Статусы

`producer_status` описывает запись у самой цели.
`OBSERVED` означает одно пригодное правило.
`readiness_condition` и `analysis_status` вычисляются только при явном обращении и учитывают цепочку зависимостей.

| Статус анализа | Значение |
|---|---|
| WAITING | Формула указывает, какие ещё нужны входы |
| INPUTS_READY | Условие TRUE, входы готовы, сама стадия ещё не завершена |
| FINISHED | Цель уже завершена |
| BOUNDARY | У цели нет видимого производителя. Внутри чужой формулы такой вход остаётся отдельным ID |
| INCOMPLETE, UNSUPPORTED, AMBIGUOUS, UNKNOWN | Запись неполна, механизм не поддержан, записи конфликтуют или состояние неизвестно |
| EXCEPTIONAL_INPUT | Есть исключительный или отменённый вход |
| CYCLE, LIMIT_EXCEEDED | Обнаружен цикл или превышен лимит обхода либо печати |

При отсутствии формулы CLI печатает прочерк.
Для отбора используйте `isnull(readiness_condition)`.
Один анализ ограничен 50 000 узлов, 50 000 шагов вывода и 8 192 символами.
На больших дампах сначала отбирайте нужные ID.
Внешний JOIN с отсутствующей строкой поддерживает только колонки по умолчанию.

## Воспроизводимая проверка

Запустите из корня проекта на JDK 21.
Тест создаст временный снимок собственной JVM, найдёт ID размеченных объектов и проверит результат через CLI.

```sh
./gradlew :hqcli:installDist
HQL_FUTURE_CLI="$PWD/hqcli/build/install/hqcli/bin/hqcli" ./gradlew :hqlib:test --tests org.hql.polygon.FutureQueriesTest --rerun-tasks
```
