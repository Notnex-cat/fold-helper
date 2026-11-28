# Fold Helper

Утилита для Samsung Galaxy Z Fold7: отключает жест «назад» у левого края, прячет полоску внизу,
включает скорость сети в строке состояния, держит свой DPI и яркость для каждого экрана.
Заменяет плагины Good Lock NavStar и QuickStar в этих пунктах. Root не нужен.

Проверено только на Z Fold7 (SM-F966B) с One UI 9 (Android 17). Интерфейс на русском.

**У приложения нет разрешения на доступ в интернет:** оно ничего никуда не отправляет и ничего не скачивает.
Это видно в [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml).

<p align="center"><img src="docs/screenshot.jpg" alt="Экран Fold Helper" width="420"></p>

## Что умеет

| Функция | Как работает | Где в коде |
|---|---|---|
| Жест «назад» слева выключен | Fold при каждой смене экрана сбрасывает чувствительность левого края, приложение возвращает 0. Плитка в шторке включает и выключает это одним касанием | [`Guard.kt`](app/src/main/java/com/notnex/gestureguard/Guard.kt), [`GuardTileService.kt`](app/src/main/java/com/notnex/gestureguard/GuardTileService.kt) |
| Скрыть полоску внизу | Системная настройка `navigation_bar_gesture_hint`, как в NavStar | [`GestureHint.kt`](app/src/main/java/com/notnex/gestureguard/GestureHint.kt) |
| Скорость сети в строке состояния | Системная настройка `quickstar_indicator_show_netspeed`, как в QuickStar | [`NetSpeed.kt`](app/src/main/java/com/notnex/gestureguard/NetSpeed.kt) |
| Свой DPI и своя яркость для каждого экрана | Применяются при складывании. Яркость из шторки запоминается для текущего экрана | [`Screens.kt`](app/src/main/java/com/notnex/gestureguard/Screens.kt), [`Density.kt`](app/src/main/java/com/notnex/gestureguard/Density.kt) |
| Ссылки открываются в приложениях | Новым и обновлённым приложениям включается «Открывать поддерживаемые ссылки» (нужен Shizuku) | [`Links.kt`](app/src/main/java/com/notnex/gestureguard/Links.kt) |
| Износ аккумулятора | Ёмкость (ASOC) и циклы в приложении и в виджете (нужен Shizuku) | [`Battery.kt`](app/src/main/java/com/notnex/gestureguard/Battery.kt) |

Постоянно работающих служб нет. Система будит приложение через JobScheduler только тогда, когда меняется
нужная настройка, поэтому на батарею оно почти не влияет.

## Установка

1. Скачайте `FoldHelper.apk` со страницы [Releases](../../releases) и установите.
2. Подключите телефон к компьютеру по `adb` (отладка по USB или по Wi-Fi) и выдайте разрешения:

   ```
   adb shell pm grant com.notnex.gestureguard android.permission.WRITE_SECURE_SETTINGS
   adb shell appops set com.notnex.gestureguard WRITE_SETTINGS allow
   adb shell cmd deviceidle whitelist +com.notnex.gestureguard
   adb shell appops set com.notnex.gestureguard AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore
   ```

3. Откройте Fold Helper. **«Отключить жест "назад" слева» включён по умолчанию:** левый жест перестанет
   работать сразу. Остальное включается в приложении.

Обновление поверх (`adb install -r`) разрешения сохраняет. После удаления и новой установки команды нужно повторить.

### Shizuku (по желанию)

Нужен только для ссылок и данных аккумулятора. Запустите [Shizuku](https://github.com/RikkaApps/Shizuku),
нажмите «Разрешить» в Fold Helper и добавьте Shizuku в исключения экономии энергии:

```
adb shell cmd deviceidle whitelist +moe.shizuku.privileged.api
```

Без root Shizuku не переживает перезагрузку, после неё его нужно запускать заново.

## Разрешения и зачем они

| Разрешение | Зачем |
|---|---|
| `WRITE_SECURE_SETTINGS` (выдаётся через adb) | Жест слева, полоска внизу, скорость сети, DPI |
| `WRITE_SETTINGS` | Яркость экрана |
| `RECEIVE_BOOT_COMPLETED` | Снова включить отслеживание после перезагрузки |
| `QUERY_ALL_PACKAGES` | Найти новые и обновлённые приложения для включения ссылок |
| Shizuku | Две команды с правами `shell`: `pm set-app-links-user-selection` и `dumpsys battery` ([`ShellService.kt`](app/src/main/java/com/notnex/gestureguard/ShellService.kt)). Больше ничего |

## Удаление

Перед удалением выключите в приложении «Отключить жест "назад" слева» и «Отключить полоску внизу»
и нажмите «Сбросить» в разделе DPI для каждого экрана: системные настройки после удаления остаются как были.
Если уже удалили:

```
adb shell settings put secure back_gesture_inset_scale_left 1.0
adb shell wm density reset
adb shell settings put global navigation_bar_gesture_hint 1
adb shell settings put secure quickstar_indicator_show_netspeed 0
```

## Ограничения

- Определение экрана и диапазоны DPI (внутренний 280–640, внешний 280–600) рассчитаны на разрешения Fold7.
- DPI меняется через скрытый системный метод `IWindowManager`. Обновление One UI может это сломать:
  тогда DPI просто перестанет меняться, приложение не упадёт.
- После раскладывания левый жест может сработать в первую секунду, пока приложение возвращает настройку.
- Число циклов аккумулятора — оценка (`mSavedBatteryUsage / 100` из `dumpsys battery`).
- Применить цвета палитры под новые обои без root нельзя (подробности ниже).

## Сборка из исходников

Нужны JDK 17+ и Android SDK с платформой 37. Укажите путь к SDK в `local.properties`
(`sdk.dir=/путь/к/Android/Sdk`) и выполните:

```
./gradlew assembleRelease
```

APK появится в `app/build/outputs/apk/release/`. Он подписан отладочным ключом вашего компьютера,
поэтому поверх версии из Releases не встанет: сначала удалите её.

Пакет `com.notnex.gestureguard` остался от первого названия, Gesture Guard.

## Что выяснено на устройстве

- Палитра обоев. При смене обоев `SystemUI` пересчитывает варианты, но не применяет их. Ручное «выкл/вкл»
  в приложении палитры вызывает `IOverlayManager.applyWallpaperColor(List, List, boolean)`. Из shell
  (Shizuku) вызов принимается, но падает на `Non-root shell cannot fabricate overlays`. Обычному приложению
  служба `overlay` не видна, а `CHANGE_OVERLAY_PACKAGES` через `pm grant` не выдаётся. Открытые broadcast'ы
  приложения палитры не помогают: `THEME_APPLY` пересчитывает палитру, только когда она выключена
  (`wallpapertheme_state=0`), а `THEME_REAPPLY` сбрасывает настройки тем.
- При смене экрана система переписывает `back_gesture_inset_scale_*`, `bottom_gesture_inset_scale`,
  `sem_task_bar_available`: у каждого экрана свои значения. На этом держится определение складывания.
- Яркость у телефона одна на оба экрана. DPI система, похоже, хранит для каждого экрана сама.
- Home Up хранит свои настройки внутри лаунчера, поэтому размер иконок дока снаружи без root не поменять.
- `dumpsys battery` из приложения недоступен даже с `DUMP` (`Can't find service: battery`).
- Каждому `bindUserService` в Shizuku нужен свой `tag`.

## Лицензия

[MIT](LICENSE)
