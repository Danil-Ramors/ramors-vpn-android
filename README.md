# RAMORS VPN для Android

Единый Android-клиент OpenConnect (`ocserv`) в стиле **Natural Titanium + Graphite** с переключателем **Team / Admins**:

- **Team:** вход по логину и паролю (без поля 2FA).
- **Admins:** отдельное поле под 6-значный 2FA-код (OTP) с вставкой из буфера. Код **никогда не сохраняется** на диск и автоматически очищается после подключения.
- Пароль (по желанию «Запомнить») хранится в зашифрованном виде через **Android Keystore (AES-256-GCM)**.
- Преднастроен сервер `ramors-vpn.duckdns.org:8443` и DNS `192.168.31.55` (`ramors.ru`, `metsukidev.ru`).
- Встроенная проверка DNS (`desk.ramors.ru`, `auth.ramors.ru`, `wiki.ramors.ru`, `mtrack.metsukidev.ru`, TCP `443`).
- Закрепление TLS-сертификата сервера (TOFU) и проверка обновлений из GitHub Releases.

## Сборка через GitHub Actions

1. Создайте пустой репозиторий `Danil-Ramors/ramors-vpn-android`.
2. Запушьте код в ветку `main` и тег `v1.0.0`.
3. Workflow `.github/workflows/build-android.yml` соберёт `libopenconnect.so` (`arm64-v8a`, NDK `r27c`, выравнивание 16 КБ) с кэшированием и выпустит APK в Releases.

### Подпись релизного APK (опционально)
Добавьте секреты в **Settings → Secrets and variables → Actions**:
- `ANDROID_KEYSTORE_BASE64` — base64 от `.jks` файла
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Без этих секретов CI всё равно соберёт рабочий APK (подписанный debug-ключом).
