package com.notnex.foldhelper;

interface IShellService {
    // Номер транзакции задан Shizuku
    void destroy() = 16777114;

    int allowAllLinks(String packageName, int userId) = 1;

    String batteryDump() = 2;

    int setNetworkChain(boolean enabled) = 3;

    int setNetworking(String packageName, boolean enabled) = 4;

    boolean setPersistentRule(int uid, boolean allow) = 5;

    int setAppEnabled(String packageName, boolean enabled, int userId) = 6;
}
