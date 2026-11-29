# Add project specific ProGuard rules here.
-keepclassmembers enum com.medusko.lagatron.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

-dontwarn androidx.compose.**
