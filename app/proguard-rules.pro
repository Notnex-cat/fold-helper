# Shizuku создаёт этот класс в своём процессе по имени
-keep class com.notnex.foldhelper.ShellService { *; }
-keep class com.notnex.foldhelper.DesktopService { *; }

# Библиотека опирается на раскладку полей своих вспомогательных классов: R8 их не трогает
-keep class org.lsposed.hiddenapibypass.** { *; }
