-dontwarn okhttp3.**
-dontwarn okio.**
-keep class kotlinx.serialization.** { *; }
# ソースは公開しているので隠す必要がない。落ちたときの記録を読めるように、名前と行番号を残す
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
