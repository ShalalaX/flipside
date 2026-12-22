# Saved settings, lineups and the library cache are kotlinx.serialization classes.
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.**
-keepclassmembers @kotlinx.serialization.Serializable class app.rerun.tv.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.rerun.tv.**$$serializer { *; }
-keepclassmembers enum app.rerun.tv.** { *; }
