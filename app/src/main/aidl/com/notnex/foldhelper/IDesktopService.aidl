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
}
