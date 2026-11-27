# Fold Helper

Раньше называлось Gesture Guard; пакет `com.notnex.gestureguard` оставлен, чтобы обновление ставилось поверх.

Личная утилита для Galaxy Z Fold7: отключает жест «назад» слева и подсказку по жестам
(`global navigation_bar_gesture_hint`, как NavStar), включает скорость сети в строке состояния
(`secure quickstar_indicator_show_netspeed`, как QuickStar), меняет DPI и яркость
по экранам, включает ссылки новым приложениям (Shizuku), показывает износ аккумулятора.
Постоянных сервисов нет, всё на JobScheduler.
Интерфейс на Compose по образцу настроек One UI (`ui/`); фоновый код от него не зависит.

## Сборка

    env JAVA_HOME=/opt/android-studio/jbr ./gradlew assembleRelease

## Установка с нуля

    adb install -r app/build/outputs/apk/release/app-release.apk
    adb shell pm grant com.notnex.gestureguard android.permission.WRITE_SECURE_SETTINGS
    adb shell appops set com.notnex.gestureguard WRITE_SETTINGS allow
    adb shell appops set com.notnex.gestureguard AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore
    adb shell cmd deviceidle whitelist +com.notnex.gestureguard
    adb shell cmd deviceidle whitelist +moe.shizuku.privileged.api

Затем один раз открыть приложение. Для ссылок и батареи запустить Shizuku и разрешить доступ.

## После перезагрузки телефона

Shizuku без root не переживает перезагрузку. Запуск через adb (команда сама находит путь):

    adb shell 'd=$(pm path moe.shizuku.privileged.api | head -1 | sed "s/package://; s#/base.apk##"); $d/lib/arm64/libshizuku.so'

Жест, DPI и яркость от Shizuku не зависят.

## Что выяснено на устройстве

- Палитра обоев (проверено на SM-F966B, One UI 9). При смене обоев `SystemUI` пересчитывает варианты,
  но не применяет их. Ручное «выкл/вкл» в приложении палитры вызывает
  `IOverlayManager.applyWallpaperColor(List, List, boolean)`: без цветов — выключить, с цветами — включить.
  Из shell (Shizuku) вызов принимается, но падает на `Non-root shell cannot fabricate overlays`.
  Обычному приложению служба `overlay` не видна (`getService` возвращает null), а
  `CHANGE_OVERLAY_PACKAGES` через `pm grant` не выдаётся. Запись настроек палитры цвета не меняет.
  Открытые broadcast'ы приложения палитры не помогают: `THEME_APPLY` пересчитывает палитру,
  только когда она выключена (`wallpapertheme_state=0`), а `THEME_REAPPLY` сбрасывает настройки тем.
- При смене экрана система переписывает `back_gesture_inset_scale_*`, `bottom_gesture_inset_scale`,
  `sem_task_bar_available`: у каждого экрана свои значения. На этом держится определение складывания.
- `dumpsys battery` из приложения недоступен даже с `DUMP` (`Can't find service: battery`).
- `provider is null` у ShizukuServiceStarter: служба не достучалась до приложения Shizuku.
- Каждому `bindUserService` нужен свой `tag`.
