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
| Жест «назад» слева выключен | Fold при каждой смене экрана сбрасывает чувствительность левого края, приложение возвращает 0. Плитка в шторке включает и выключает это одним касанием | [`Guard.kt`](app/src/main/java/com/notnex/foldhelper/Guard.kt), [`GuardTileService.kt`](app/src/main/java/com/notnex/foldhelper/GuardTileService.kt) |
| Скрыть полоску внизу | Системная настройка `navigation_bar_gesture_hint`, как в NavStar | [`GestureHint.kt`](app/src/main/java/com/notnex/foldhelper/GestureHint.kt) |
| Скорость сети в строке состояния | Системная настройка `quickstar_indicator_show_netspeed`, как в QuickStar | [`NetSpeed.kt`](app/src/main/java/com/notnex/foldhelper/NetSpeed.kt) |
| Фон значка батареи | Выключает пилюлю вокруг процента заряда, `show_battery_background` | [`BatteryBackground.kt`](app/src/main/java/com/notnex/foldhelper/BatteryBackground.kt) |
| Скрыть значки в строке состояния | Будильник, звук, VPN, Wi-Fi, Bluetooth, NFC и ещё два десятка (кроме батареи) — через `icon_blacklist` | [`StatusIcons.kt`](app/src/main/java/com/notnex/foldhelper/StatusIcons.kt) |
| Свой DPI и своя яркость для каждого экрана | Применяются при складывании. Яркость из шторки запоминается для текущего экрана | [`Screens.kt`](app/src/main/java/com/notnex/foldhelper/Screens.kt), [`Density.kt`](app/src/main/java/com/notnex/foldhelper/Density.kt) |
| Скорость анимаций | Три ползунка от 0 до 2×: окна, переходы, длительность анимаций — как в параметрах разработчика | [`Animations.kt`](app/src/main/java/com/notnex/foldhelper/Animations.kt) |
| Ссылки открываются в приложениях | Новым и обновлённым приложениям включается «Открывать поддерживаемые ссылки» (нужен Shizuku) | [`Links.kt`](app/src/main/java/com/notnex/foldhelper/Links.kt) |
| Питание мимо аккумулятора | Пока подключён кабель, телефон работает от него, а аккумулятор не заряжается, как «Приостановить подачу питания по USB» в Game Booster, но не только в играх. Есть плитка «Прямое питание» для шторки. `pass_through` | [`PassThrough.kt`](app/src/main/java/com/notnex/foldhelper/PassThrough.kt), [`PassThroughTileService.kt`](app/src/main/java/com/notnex/foldhelper/PassThroughTileService.kt) |
| Интернет приложениям | Закрывает выбранным приложениям, своим и системным, интернет полностью: Wi-Fi, мобильные данные, через VPN тоже. Два слоя через Shizuku: цепочка файрвола `OEM_DENY_3` (`cmd connectivity`) закрывает сразу, а правила Samsung `setFirewallRuleWifi` и `setFirewallRuleMobileData` система хранит и сама применяет при каждой загрузке, поэтому запрет остаётся после перезагрузки и без Shizuku. Ограничение Samsung: приложению, закрытому до последней перезагрузки, интернет вернётся только после следующей. Список запретов приложение сверяет с системой при каждом открытии, поэтому после переустановки Fold Helper переключатели показывают правду. Ядра системы (uid меньше 10000) и приложений с общим uid в списке нет | [`NetBlock.kt`](app/src/main/java/com/notnex/foldhelper/NetBlock.kt) |
| Отключение системных приложений | То же, что `pm disable-user` с компьютера, только из приложения (нужен Shizuku). Поиск, иконки. Ядро Android, системный интерфейс, настройки, телефон, текущий лаунчер и клавиатура в список не попадают | [`AppDisable.kt`](app/src/main/java/com/notnex/foldhelper/AppDisable.kt) |
| Экспорт и импорт настроек | Меню ⋮ на главном экране: файл JSON с настройками приложения (DPI и яркость по экранам, переключатели), системными значениями, которыми оно управляет, отключёнными приложениями и запретами интернета. После сброса телефона импорт возвращает всё: отключение и запреты применятся сами, как только будет Shizuku, а для ещё не установленных приложений — после их установки | [`Backup.kt`](app/src/main/java/com/notnex/foldhelper/Backup.kt) |
| Износ аккумулятора | Ёмкость (ASOC) и циклы в приложении и в виджете. Ёмкость — штатным `BatteryManager` (право `BATTERY_STATS`), циклы есть только в `dumpsys battery`, их читает Shizuku | [`Battery.kt`](app/src/main/java/com/notnex/foldhelper/Battery.kt) |

Постоянно работающих служб нет. Система будит приложение через JobScheduler только тогда, когда меняется
нужная настройка, поэтому на батарею оно почти не влияет.

## Что нового

### 4.4

- **Отключение системных приложений** (нужен Shizuku). Поиск, иконки, фильтр «Все / Включённые / Отключённые».
  То, без чего телефон не загрузится, в список не попадает.
- Число циклов аккумулятора подтягивается сразу после запуска Shizuku, нажатие на карточку перечитывает данные.
- Исправлено падение при складывании и раскладывании.

### 4.3

- Ёмкость аккумулятора (ASOC) читается без Shizuku, если выдать приложению право `BATTERY_STATS`
  (команда в «Установке»). Для числа циклов Shizuku по-прежнему нужен.

### 4.2

- **Интернет приложениям.** Полностью закрывает выбранным приложениям, своим и системным, выход в сеть:
  Wi-Fi, мобильные данные, через VPN тоже. Запрет остаётся после перезагрузки без Shizuku; Shizuku нужен
  только чтобы переключить. Поиск, иконки, системные приложения в отдельном списке.
- **Питание мимо аккумулятора.** Пока подключён кабель, телефон работает от него и не заряжает аккумулятор.
  Переключается и плиткой «Прямое питание» в шторке.
- **Без фона у значка батареи.** Просто процент заряда вместо пилюли.
- **Скрытие значков в строке состояния.** Будильник, звук, VPN, Wi-Fi, Bluetooth, NFC и ещё два десятка.
- **Скорость анимаций.** Три ползунка от 0 до 2×, как в параметрах разработчика.
- Интерфейс разбит на разделы, как настройки One UI; на внутреннем экране список и раздел стоят рядом.
- Новое имя пакета — `com.notnex.foldhelper` вместо `com.notnex.gestureguard`, под стать названию.
- Приложение теперь собрано под старый Android (`targetSdk 22`): так фон батареи и питание мимо аккумулятора
  работают без Shizuku. Ставится только через `adb` с флагом. Как перейти с 3.6 — в «Установке».

### 3.6

Первая публичная версия: жест «назад» слева, полоска внизу, скорость сети, свой DPI и яркость для каждого
экрана, ссылки в приложениях, износ аккумулятора.

## Установка

Приложение намеренно собрано под Android 5.1 (`targetSdk 22`): только таким приложениям система ещё
разрешает менять закрытые системные настройки — фон значка батареи и питание мимо аккумулятора — без Shizuku.
Поэтому с телефона его не установить, только через `adb` с особым флагом.

1. Скачайте `FoldHelper.apk` со страницы [Releases](../../releases).
2. Подключите телефон к компьютеру по `adb` (отладка по USB или по Wi-Fi), установите и выдайте разрешения:

   ```
   adb install --bypass-low-target-sdk-block FoldHelper.apk
   adb shell pm grant com.notnex.foldhelper android.permission.WRITE_SECURE_SETTINGS
   adb shell cmd deviceidle whitelist +com.notnex.foldhelper
   adb shell appops set com.notnex.foldhelper AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore
   adb shell pm grant com.notnex.foldhelper android.permission.BATTERY_STATS
   ```

3. Откройте Fold Helper. При первом запуске Android покажет экран проверки разрешений — нажмите «Продолжить».
   **«Отключить жест "назад" слева» включён по умолчанию:** левый жест перестанет работать сразу.
   Остальное включается в приложении.

Обновление поверх (`adb install -r --bypass-low-target-sdk-block`) разрешения и настройки сохраняет.

### Переход с 3.6

С 4.2 у приложения другое имя пакета, поэтому оно ставится рядом с 3.6, а не поверх. Удалите 3.6
(`adb uninstall com.notnex.gestureguard` или как обычное приложение), затем установите новую версию и выдайте
разрешения командами выше. Отключённый жест слева и скрытая полоска останутся как были: это системные
настройки. DPI, яркость по экранам и переключатели внутри приложения нужно выставить заново.

### Shizuku (по желанию)

Нужен только для ссылок, запрета интернета, отключения системных приложений и числа циклов аккумулятора. Запустите [Shizuku](https://github.com/RikkaApps/Shizuku),
нажмите «Разрешить» в Fold Helper и добавьте Shizuku в исключения экономии энергии:

```
adb shell cmd deviceidle whitelist +moe.shizuku.privileged.api
```

Без root Shizuku не переживает перезагрузку, после неё его нужно запускать заново.

## Разрешения и зачем они

| Разрешение | Зачем |
|---|---|
| `WRITE_SECURE_SETTINGS` (выдаётся через adb) | Жест слева, полоска внизу, скорость сети, значки строки состояния, скорость анимаций, DPI |
| `WRITE_SETTINGS` (выдаётся при установке) | Яркость экрана, фон значка батареи, питание мимо аккумулятора |
| `RECEIVE_BOOT_COMPLETED` | Снова включить отслеживание после перезагрузки |
| `BATTERY_STATS` (выдаётся через adb) | Ёмкость аккумулятора (ASOC) без Shizuku |
| `QUERY_ALL_PACKAGES` | Найти новые и обновлённые приложения для включения ссылок, список приложений для запрета интернета |
| Shizuku | Команды с правами `shell`: `pm set-app-links-user-selection`, `pm disable-user` и `pm enable`, `dumpsys battery`, `cmd connectivity set-chain3-enabled` и `set-package-networking-enabled`, правила Samsung в `INetworkPolicyManager` ([`ShellService.kt`](app/src/main/java/com/notnex/foldhelper/ShellService.kt)). Больше ничего. Запрет интернета без Shizuku невозможен на любом targetSdk: разрешение `NETWORK_SETTINGS` есть у `shell`, а приложению его не выдать |

## Удаление

Перед удалением выключите в приложении «Отключить жест "назад" слева» и «Отключить полоску внизу»
и нажмите «Сбросить» в разделе DPI для каждого экрана, а в «Интернет приложениям» откройте всем доступ
и перезагрузите телефон: системные настройки и правила Samsung после удаления остаются как были.
Если уже удалили:

```
adb shell settings put secure back_gesture_inset_scale_left 1.0
adb shell wm density reset
adb shell settings put global navigation_bar_gesture_hint 1
adb shell settings put secure quickstar_indicator_show_netspeed 0
adb shell cmd connectivity set-chain3-enabled false
```

## Ограничения

- Определение экрана и диапазоны DPI (внутренний 280–640, внешний 280–600) рассчитаны на разрешения Fold7.
- DPI меняется через скрытый системный метод `IWindowManager`. Обновление One UI может это сломать:
  тогда DPI просто перестанет меняться, приложение не упадёт.
- После раскладывания левый жест может сработать в первую секунду, пока приложение возвращает настройку.
- Число циклов аккумулятора — оценка (`mSavedBatteryUsage / 100` из `dumpsys battery`).

## Сборка из исходников

Нужны JDK 17+ и Android SDK с платформой 37. Укажите путь к SDK в `local.properties`
(`sdk.dir=/путь/к/Android/Sdk`) и выполните:

```
./gradlew assembleRelease
```

APK появится в `app/build/outputs/apk/release/`. Он подписан отладочным ключом вашего компьютера,
поэтому поверх версии из Releases не встанет: сначала удалите её.


## Лицензия

[MIT](LICENSE)
