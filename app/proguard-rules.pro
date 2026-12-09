# JNI entry points must keep their names (engine-llm NativeBridge).
-keepclasseswithmembernames class app.karin.engine.llm.NativeBridge { native <methods>; }
-keep class app.karin.engine.llm.NativeBridge { *; }
# TDLib generated classes (added when :sync-telegram lands).
-dontwarn org.conscrypt.**
