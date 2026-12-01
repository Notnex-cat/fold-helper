package com.notnex.foldhelper;

import android.os.ParcelFileDescriptor;

interface IShellService {
    // Номер транзакции задан Shizuku
    void destroy() = 16777114;

    int allowAllLinks(String packageName, int userId) = 1;

    String batteryDump() = 2;

    int setNetworkChain(boolean enabled) = 3;

    int setNetworking(String packageName, boolean enabled) = 4;

    boolean setPersistentRule(int uid, boolean allow) = 5;

    int setAppEnabled(String packageName, boolean enabled, int userId) = 6;

    // Файлы Android/data и Android/obb. Запись списка: "d|размер|mtime|имя" или "f|размер|mtime|имя";
    // список отдаётся страницами по имени (offset, limit), чтобы большая папка не превысила лимит транзакции
    List<String> listDir(String path, int offset, int limit) = 7;

    String stat(String path) = 8;

    ParcelFileDescriptor openFile(String path, String mode) = 9;

    boolean createFile(String path, boolean directory) = 10;

    boolean deletePath(String path) = 11;

    boolean renamePath(String from, String to) = 12;

    // appops set <пакет> <операция> <режим>
    int setAppOp(String packageName, String op, String mode) = 13;

    // cmd package install -r: APK приходит дескриптором и подаётся в stdin; size — его точный размер
    int installApk(in ParcelFileDescriptor apk, long size) = 14;
}
