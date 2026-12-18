# Add project specific ProGuard rules here.
-keepclassmembers class * {
    @com.google.gson.annotations.SerialName <methods>;
}
-keep class com.duopad.controller.** { *; }
