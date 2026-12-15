package com.notnex.foldhelper;

import android.view.Surface;
import android.view.MotionEvent;
import android.view.KeyEvent;

interface IDesktopService {
    // Номер транзакции задан Shizuku
    void destroy() = 16777114;

    // Создаёт дисплей-наложение width×height/dpi и зеркало в surface. client — токен приложения: при его гибели всё откатывается.
    // Возвращает id дисплея-наложения или отрицательный код ошибки
    int start(int width, int height, int dpi, in Surface surface, IBinder client) = 15;

    // null — отцепить (окно скрыто)
    void setSurface(in Surface surface) = 16;

    oneway void injectMotion(in MotionEvent event) = 17;

    oneway void injectKey(in KeyEvent event) = 18;

    void stop() = 19;

    // Режим ноутбука: зеркало подгоняется под новый размер дисплея-наложения
    void resizeMirror(int width, int height) = 20;

    // true — клавиатура на экране телефона, false — на самом дисплее-наложении
    void setImeOnPhone(boolean onPhone) = 21;

    // Плотность дисплея-наложения без его пересоздания (запасной путь, если приложению вызов не удался)
    void setDensity(int dpi) = 22;

    // Политика клавиатуры дисплея-наложения: 0 — на нём самом, 2 — скрыта
    void setImePolicy(int policy) = 23;

    // Виртуальная HID-клавиатура (uhid); отчёт — 8 байт boot-клавиатуры: модификаторы, 0, до 6 кодов
    void keyboardOpen() = 24;

    oneway void keyboardReport(in byte[] report) = 25;

    void keyboardClose() = 26;

    // Закрывает приложения на дисплее-наложении (корневые задачи Samsung и лаунчер остаются)
    void closeAllApps() = 28;

    // Активное окно (верхняя задача приложения на дисплее-наложении): закрыть и развернуть/вернуть; номер задачи или -1
    int closeActiveWindow() = 29;

    int toggleMaximizeActive() = 30;

    // Запись экрана дисплея-наложения в файл: 0 — пошла, иначе отрицательный код
    int startRecording(String path) = 31;

    void stopRecording() = 32;

    // Расположение окон приложений: JSON с компонентами и границами
    String saveLayout() = 33;

    void restoreLayout(String json) = 34;
}
