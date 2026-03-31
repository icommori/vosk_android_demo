-keep class com.sun.jna.* { *; }
-keepclassmembers class * extends com.sun.jna.* { public *; }
-dontwarn java.awt.**

# JNI: UsbIsochronousReader native methods + DataCallback interface called from C++
-keep class org.vosk.demo.UsbIsochronousReader { *; }
-keep interface org.vosk.demo.UsbIsochronousReader$DataCallback { *; }
