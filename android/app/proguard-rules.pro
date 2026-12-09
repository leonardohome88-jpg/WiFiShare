# org.json es del framework; el motor usa reflexión mínima. Conservar nombres para trazas legibles.
-keepattributes SourceFile,LineNumberTable
-keep class com.journeyapps.barcodescanner.** { *; }
-dontwarn org.json.**
