# R8 full mode is on (AGP default / android.enableR8.fullMode=true).
# AIDL interfaces are only referenced by descriptor strings generated at compile time;
# no reflective lookups, so no keep rules are needed.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
