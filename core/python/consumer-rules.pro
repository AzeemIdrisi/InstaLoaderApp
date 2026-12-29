# Python finds Java members by name through reflection.
-keep class com.chaquo.python.** { *; }
-keep interface com.alphacorp.instaloader.core.python.EventSink { *; }
-keep class * implements com.alphacorp.instaloader.core.python.EventSink {
    public void emit(java.lang.String);
}
