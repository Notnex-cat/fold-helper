package com.notnex.gestureguard;

interface IShellService {
    // Номер транзакции задан Shizuku
    void destroy() = 16777114;

    int allowAllLinks(String packageName, int userId) = 1;

    String batteryDump() = 2;

    int setBatteryBackground(boolean shown) = 3;
}
