# Keep rules for Babofon (R8 full mode)
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# libphonenumber (let R8 strip unused APIs while ignoring optional metadata/geo warnings)
-dontwarn com.google.i18n.phonenumbers.**

# Keep Android entry points (activities, services, receivers)
-keep public class * extends android.app.Activity
-keep public class * extends android.telecom.InCallService
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.app.Service
