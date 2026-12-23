# Hand-off для независимого ревью ChatGPT

## Текущая операция

- Исправление restore rollback и согласование CI между PR #19 и #33.
- Оба PR остаются открытыми; merge, version bump и релиз не выполнялись.

## PR #19 / текущий HEAD

- Ветка: `test/yandex-sync-engine`
- Последний проверенный кодовый HEAD: `c863476b4a2871bd885edfd1b684931b2fe5d432`
- Worktree: `/tmp/onlyforus-pr19`
- Commits ночного спринта:
  - `fa457d12311665dc700b59635a05252f1bff3c56` — защитить restore media и доступ к фото пары
  - `e0011fad26fb6e20b18be2e475337f2f9fe633f0` — сохранить rollback-копию и добавить SQL rollback-тест
  - `de47094acafe1cdfbba9a0a8f16f40e1598a711c` — API 21-compatible `Os.rename`
  - `22cecf381b28f804a53199c2ad74f3ad4237cb84` — portable rename seam для Robolectric
  - `e95c377` — state machine для single-shot rollback и регрессионные тесты install/rollback/DB failures
  - `3e5c932`, `52c7d78` — перенести CI hardening PR #33 в PR #19
  - `c863476` — удалить повторную загрузку одноимённого v4 artifact

## Изменения в PR #19

- `app/src/main/java/com/example/data/backup/CoupleBackupManager.kt`
  - каждый media restore отслеживает состояние `PREPARED`, `ORIGINAL_MOVED`, `INSTALLED`, `ROLLED_BACK`, `COMMITTED`;
  - rollback запускается один раз; ошибка rollback не удаляет rollback-файл;
  - `Result.failure` сообщает о сбое rollback и путь recovery-файла;
  - Room schema/rows валидируются до транзакции; media ставится из sibling temp через `Os.rename` (API 21+);
  - при успешной DB транзакции резервные копии старых media очищаются; временные файлы проверяются тестами.
- `app/src/main/res/xml/backup_rules.xml`
  - исключены Room database, SharedPreferences и локальные директории media из Android full backup.
- `app/src/main/res/xml/data_extraction_rules.xml`
  - cloud-backup и device-transfer исключают базы, preferences и media.
- `app/src/main/java/com/example/data/CoupleRepository.kt`
  - `setHomePhoto()` теперь проверяет членство текущего пользователя в паре.
- `app/src/test/java/com/example/data/backup/CoupleBackupManagerTest.kt`
  - добавлены install-rename failure after original move, rollback-rename failure, SQL failure after media install;
  - проверки сохранности исходных байтов, неизменности Room, staging/temp cleanup, сохранения recovery-файла и исходного архива.
- `app/src/test/java/com/example/data/yandex/YandexDiskSyncEngineTest.kt`
  - добавлена проверка, что `setHomePhoto()` не изменяет и не ставит в outbox фотографию чужой пары.
- `.github/workflows/main.yml`
  - совпадает с версией PR #33; PR checks используют только `contents: read` и не получают signing secrets;
  - signing отделён в trusted job; publish имеет только `contents: write` и запускается только после push в main;
  - unit test report artifact загружается единожды.

## Проверки

- Run `51236952026` на `c863476b4a2871bd885edfd1b684931b2fe5d432`: `success`; `testDebugUnitTest`, `lintDebug`, `assembleDebug` прошли. Release signing/publish jobs были пропущены для PR branch.
- `testDebugUnitTest` включает `DatabaseMigrationTest.upgradesVersionsOneThroughFiveWithoutLosingLocalData`; цепочка v4→v5→v6 выполняется без изменений тела исторической v4→v5 миграции.
- Локальный Gradle не запустился: AGP `9.1.1` отсутствует в кэше и `dl.google.com` не разрешается DNS.
- GitHub Secret Scanning API отключён для репозитория (404); изменённые source diffs дополнительно проверены на credential patterns вручную.

## Что пока не подтверждено

- Реальная двусторонняя синхронизация через Yandex Disk.
- Работа на двух физических устройствах.
- Физическое Android поведение `Os.rename` в restore. Unit-тесты используют portable rename seam в Robolectric.

## Безопасность CI

- Отдельная ветка: `ci/harden-workflow`
- Текущий HEAD: `ccfdc554dc0f339a4f46c6a0283fb0a7f0f1f374`
- PR: https://github.com/ariosdafamous/onlyforus/pull/33
- Workflow совпадает с PR #19.
- Workflow_dispatch run `51174973691` на `ccfdc554...` завершён `success`; unit tests, lint и assembleDebug прошли.
- Состояние `release-signing` environment settings API пока не подтвердило protections (GET вернул 404 до первого trusted run). Не утверждать, что GitHub environment требует reviewer approval.
- Запланирована отдельная trusted `release/**` validation ветка для signed APK; publish должен быть skipped, поскольку publish condition разрешает только push main.
