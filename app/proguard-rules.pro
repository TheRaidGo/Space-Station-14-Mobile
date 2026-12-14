-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.spacestation14.launcher.**$$serializer { *; }
-keepclassmembers class dev.spacestation14.launcher.** {
    *** Companion;
}
-keepclasseswithmembers class dev.spacestation14.launcher.** {
    kotlinx.serialization.KSerializer serializer(...);
}