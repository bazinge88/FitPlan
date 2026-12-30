# Fit 3.0 R8 rules (release only).
# Room 生成的数据库实现通过类名反射加载，必须保留。
-keep class com.suyi.fit.data.FitDatabase_Impl { *; }
-keep class * extends androidx.room.RoomDatabase { <init>(); }
# 枚举名写入 Room 与备份 JSON，重命名会破坏既有数据。
-keep enum com.suyi.fit.domain.** { *; }
# MediaPipe Tasks Vision：JNI/反射/Protobuf 与 AutoValue 保留规则（release 开启 R8 必需）。
-keep class com.google.mediapipe.** { *; }
-keep class * implements com.google.mediapipe.** { *; }
-keepclassmembers class com.google.mediapipe.**$$ExternalSyntheticLambda* { *; }
-keep class com.google.protobuf.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { *; }
-dontwarn com.google.protobuf.**
-keep class com.google.common.flogger.** { *; }
-dontwarn javax.lang.model.**
-dontwarn com.google.mediapipe.proto.CalculatorProfileProto$CalculatorProfile
-dontwarn com.google.mediapipe.proto.GraphTemplateProto$CalculatorGraphTemplate
# 保留行号，便于 release 崩溃定位。
-keepattributes SourceFile,LineNumberTable
