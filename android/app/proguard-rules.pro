# Reglas ProGuard / R8 para Sol, Luz y Leyenda
-keep class com.toretto.soleilrecomp.NativeEngine { *; }
-keep class com.toretto.soleilrecomp.MainActivity { *; }
-keep class com.toretto.soleilrecomp.ShareCardProvider { *; }
-keepclassmembers enum com.toretto.soleilrecomp.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
