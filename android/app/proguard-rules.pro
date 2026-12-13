# kotlinx.serialization keeps its generated serializers through its own rules.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class dev.brain.core.model.**$$serializer { *; }
-keepclassmembers class dev.brain.core.model.** { *** Companion; }
-keepclasseswithmembers class dev.brain.core.model.** { kotlinx.serialization.KSerializer serializer(...); }
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
