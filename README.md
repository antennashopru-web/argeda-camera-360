# ARGEDA Камера 360 (Android, Kotlin)

Съёмка 360° фотосфер основной камерой телефона, без внешней 360-камеры.

- **Съёмка**: приложение по гироскопу ведёт по 30 точкам (горизонт 12, +45° 8, −45° 8, зенит, надир). Кадр снимается сам, когда круг наведён на жёлтую точку и телефон неподвижен. Экспозиция и баланс белого фиксируются после первого кадра.
- **Склейка**: на телефоне, в equirectangular 4096×2048 с мягкими швами (`Stitcher.kt`).
- **Сохранение**: в галерею `Pictures/ARGEDA Camera 360` с метаданными GPano (XMP), поэтому Google Фото, Facebook, VK и др. показывают снимок как 360.
- **Просмотр**: встроенный 360-просмотрщик (OpenGL), палец — осмотреться, щипок — зум.
- **Скачать / Отправить / Открыть в…**: системные диалоги Android.

Сборка: `./gradlew assembleRelease` (нужен Android SDK 35, JDK 17+). APK: `app/build/outputs/apk/release/app-release.apk`.
Android 8.0+.

## Обновления

Приложение при запуске проверяет последний релиз в этом репозитории и показывает плашку «Доступно обновление».
Чтобы выпустить новую версию: поднимите `versionCode`/`versionName` в `app/build.gradle.kts`, затем создайте тег `vX.Y`
(например `git tag v1.2 && git push origin v1.2`). GitHub Actions соберёт подписанный APK и опубликует релиз.

Для подписи в Actions нужны секреты репозитория (Settings → Secrets and variables → Actions):
`ARGEDA_KEYSTORE_BASE64`, `ARGEDA_KEYSTORE_PASSWORD`, `ARGEDA_KEY_ALIAS`, `ARGEDA_KEY_PASSWORD`.
Сам ключ (`*.jks`) и пароли в репозиторий не кладутся.

Локальная подпись: положите `argeda-release.jks` и `keystore.properties` в корень проекта.
