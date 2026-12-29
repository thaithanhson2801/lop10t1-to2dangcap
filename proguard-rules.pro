-injars target/sod-discord-bot.jar
-outjars target/sod-discord-bot-obfuscated.jar

-libraryjars <java.home>/jmods/java.base.jmod
-libraryjars <java.home>/jmods/java.desktop.jmod
-libraryjars <java.home>/jmods/java.logging.jmod
-libraryjars <java.home>/jmods/java.management.jmod
-libraryjars <java.home>/jmods/java.naming.jmod
-libraryjars <java.home>/jmods/java.net.http.jmod
-libraryjars <java.home>/jmods/java.sql.jmod
-libraryjars <java.home>/jmods/java.xml.jmod

-dontoptimize
-dontusemixedcaseclassnames
-repackageclasses vn.z
-allowaccessmodification
-keepattributes Exceptions,InnerClasses,Signature,SourceFile,LineNumberTable
-adaptclassstrings
-adaptresourcefilenames
-adaptresourcefilecontents
-ignorewarnings

-keep public class vn.sodbot.Main {
    public static void main(java.lang.String[]);
}

-keep public class vn.sodbot.listeners.** {
    public *;
}

-keep public class vn.sodbot.commands.** {
    public *;
}

-keepclassmembers class vn.sodbot.storage.GameStore$Data {
    <fields>;
}
-keepclassmembers class vn.sodbot.storage.GameStore$GameState {
    <fields>;
}
-keepclassmembers class vn.sodbot.economy.GamblingService$Data {
    <fields>;
}
-keepclassmembers class vn.sodbot.economy.GamblingService$Account {
    <fields>;
}
-keepclassmembers class vn.sodbot.economy.GamblingService$StoredCode {
    <fields>;
}
-keepclassmembers class vn.sodbot.economy.GamblingService$RoundState {
    <fields>;
}
-keepclassmembers class vn.sodbot.economy.GamblingService$StoredBet {
    <fields>;
}

-keep class net.dv8tion.** { *; }
-keep class com.google.gson.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class org.slf4j.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.** { *; }
