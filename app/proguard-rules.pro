# kotlinx.serialization ships its own consumer rules; keep the generated
# serializers of our models explicitly as a belt-and-braces measure.
-keepclassmembers @kotlinx.serialization.Serializable class io.github.explorew.firetvhome.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepattributes *Annotation*, InnerClasses, Signature

# Keep readable stack traces in the on-device crash log.
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

# OkHttp optional platform integrations.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
