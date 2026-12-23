# Huawei GMS Helper (Android App)

Нативное Android-приложение на Kotlin для диагностики прошивки Huawei (EMUI / HarmonyOS) и быстрой настройки Google-приложений (Aurora Store, microG HW, GBox) прямо со смартфона.

## Возможности
- Автоматическая диагностика модели Huawei, версии Android и EMUI/HarmonyOS.
- Умная рекомендация: определяет, поддерживает ли прошивка нативную подмену подписи (`EMUI 13.1+` / `HarmonyOS 3.1+`) или требуется контейнер `GBox` (`EMUI 12 / 13.0`, например Huawei Nova 10 SE).
- Встроенная загрузка актуальных версий **Aurora Store** (GitLab API), **microG Services (HW)** и **microG Companion (HW)** (GitHub API) с полосой прогресса.
- Корректный запуск системного установщика APK через `FileProvider`.
- Быстрые переходы в самопроверку microG, разрешения и настройки батареи EMUI.

## Скачать APK
Готовый файл `HuaweiGMSHelper-v1.0.apk` автоматически собирается через GitHub Actions и доступен в разделе **Releases** этого репозитория.
