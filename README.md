# Gesture Guard

Личная утилита для Galaxy Z Fold7: отключает жест «назад» слева, меняет шрифт и яркость
по экранам, включает ссылки новым приложениям (Shizuku), показывает износ аккумулятора.
Постоянных сервисов нет, всё на JobScheduler.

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

## Что выяснено на устройстве

- При смене экрана система переписывает `back_gesture_inset_scale_*`, `bottom_gesture_inset_scale`,
  `sem_task_bar_available`: у каждого экрана свои значения. На этом держится определение складывания.
- `dumpsys battery` из приложения недоступен даже с `DUMP` (`Can't find service: battery`).
- `provider is null` у ShizukuServiceStarter: служба не достучалась до приложения Shizuku.
- Каждому `bindUserService` нужен свой `tag`.
