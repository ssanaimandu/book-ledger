# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.bookledger.data.backup.**$$serializer { *; }
-keepclassmembers class com.bookledger.data.backup.** {
    *** Companion;
}
-keepclasseswithmembers class com.bookledger.data.backup.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.bookledger.data.remote.**$$serializer { *; }
-keepclassmembers class com.bookledger.data.remote.** {
    *** Companion;
}
-keepclasseswithmembers class com.bookledger.data.remote.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room entities
-keep class * extends androidx.room.RoomDatabase
-keep class com.bookledger.data.local.db.entity.** { *; }

# ML Kit ComponentRegistrar (prevent R8 Full Mode from stripping no-arg constructors & methods)
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
    java.util.List getComponents();
}
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_barcode.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_korean.** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
-keep class androidx.camera.core.impl.MetadataHolderService { *; }
-keep public class androidx.camera.camera2.Camera2Config$DefaultProvider { *; }

# Ktor / OkHttp / Coroutines warnings
-dontwarn io.ktor.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
