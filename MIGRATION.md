# OnlyForUs: Firebase → Яндекс + GigaChat (паспорт миграции)

> Статус: миграция кода завершена, Firebase и Google-сервисы полностью удалены.  
> Application ID: `com.aistudio.lyovaulyasha.qmrtxk`  
> Namespace: `com.example`

## 1. Итоговая архитектура

- **Авторизация:** Яндекс ID (`com.yandex.android:authsdk:3.3.0`), OAuth Client ID `5ffe3e5993de47979fcabc3c59165e39`. Токен шифруется в **Android Keystore (AES-256-GCM)**.
- **Локальная база (offline-first):** Room (`onlyforus.db`), UUID, `revision`, `updatedAt`/`createdAt`, tombstones `deletedAt`, очередь `pending_sync_ops` и дедупликация `processed_events`.
- **Общие данные пары:** Яндекс Диск REST API (`https://cloud-api.yandex.net/v1/disk/`), общая папка (по умолчанию `disk:/OnlyForUs`, редактируется на каждом телефоне): `couple.json`, журнал изменений `changes/*.json` и фото воспоминаний `media/*.jpg`.
- **ИИ:** бесплатный **GigaChat API** (`GIGACHAT_API_PERS`) без банковской карты. Ключ авторизации (Base64) вводится пользователем внутри приложения (**Профиль → Помощник ИИ · GigaChat**) и хранится зашифрованным в **Android Keystore**. В APK и GitHub ключей нет.
- **Сертификаты TLS:** официальные корневой и промежуточный сертификаты Минцифры (`res/raw/russian_trusted_*.pem`), подключены через `res/xml/network_security_config.xml` **строго** для `sberbank.ru` и `giga.chat` (проверка SSL везде включена).

## 2. Что удалено

- `google-services` plugin, Firebase BOM/Firestore/Auth/AI/App Check, Credential Manager, Google ID.
- `app/google-services.json`, `app/ai_studio_code.json`, `app/src/main/res/values/firebase_applet_config.xml`.
- `AppCheckInit.kt`, `CoupleFirestoreRepository.kt`, `FirestoreModels.kt`, `FirestoreErrorHandler.kt`.
- `firebase.json`, `firebase-blueprint.json`, `firestore.rules`, `firestore.test.js`.
- `cloud-function/` и переменная `YANDEX_GPT_PROXY_URL` (заменены на бесплатный GigaChat без карты).

## 3. Сборка релизного APK (GitHub Actions)

Workflow `.github/workflows/main.yml` собирает подписанный `app-release.apk` при push в `main` или `yandex-migration` (а также вручную через `workflow_dispatch`) и проверяет SHA-256 сертификата (`1926B993B624E6C8544D08DB13CF2EE201256D0A717756204C2D3931EA1F0187`).

Используются только 4 секрета репозитория:
- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_PASSWORD`
- `ANDROID_KEY_ALIAS`

## 4. Чеклист после установки на оба телефона

1. В `oauth.yandex.ru` для `OnlyForUs` включить права `cloud_api:disk.read`, `cloud_api:disk.write`, `cloud_api:disk.info` (не `app_folder`).
2. Войти каждому пользователю через свой Яндекс ID.
3. Лёва создаёт общую папку `OnlyForUs` на Яндекс Диске и приглашает Ульяшу с правом редактирования; Ульяша принимает приглашение и при подключении указывает фактическое имя папки на своём Диске.
4. Перевыпустить ключ GigaChat в `developers.sber.ru/studio` (если старый был раскрыт) и ввести его на каждом телефоне в **Профиль → Помощник ИИ · GigaChat → Настроить → Проверить**.
