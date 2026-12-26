# Chaquopy calls into these from Python by reflection.
-keep class com.chaquo.python.** { *; }

# Kotlin lambdas handed to Python as progress callbacks are invoked reflectively.
-keep class com.alphacorp.instaloader.data.python.** { *; }
-keepclassmembers class * implements kotlin.jvm.functions.Function8 { public *; }

# Encrypted preferences / Tink
-keep class androidx.security.crypto.** { *; }
-dontwarn javax.annotation.**
