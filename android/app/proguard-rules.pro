# ProGuard 规则（release 构建使用）
# Retrofit / Gson 数据模型保留
-keep class com.alma.data.model.** { *; }
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn okhttp3.**
-dontwarn retrofit2.**