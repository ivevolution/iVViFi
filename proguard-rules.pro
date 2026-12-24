-keepattributes *Annotation*,InnerClasses,EnclosingMethod,Signature
-dontwarn android.net.wifi.**
-dontwarn android.telephony.**
-dontwarn android.location.**
-dontwarn android.view.**

-keep public class com.ivvifi.analyzer.MainActivity { *; }
-keep public class com.ivvifi.analyzer.ApDetailTableActivity { *; }
-keep public class com.ivvifi.analyzer.TrackingForegroundService { *; }

-keep public class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
