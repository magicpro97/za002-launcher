# R8 full mode is on (AGP default / android.enableR8.fullMode=true).
# AIDL interfaces are only referenced by descriptor strings generated at compile time;
# no reflective lookups, so no keep rules are needed.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}

# SSHD loads provider registrars and EdDSA primitives by class name.
-keep class org.apache.sshd.common.util.security.**SecurityProviderRegistrar { *; }
-keep class net.i2p.crypto.eddsa.** { *; }
# Listener proxies are created dynamically. Preserve their interfaces and method signatures.
-keep interface org.apache.sshd.**Listener { *; }
-keepnames class org.apache.sshd.**
# JMX is skipped on Android. No encrypted PEM keys or JDK-specific X509 keys here.
-dontwarn javax.management.MBeanException
-dontwarn javax.management.ReflectionException
-dontwarn javax.security.auth.login.CredentialException
-dontwarn javax.security.auth.login.FailedLoginException
-dontwarn sun.security.x509.X509Key
# BuiltinIoServiceFactoryFactories instantiates this class through reflection.
-keep class org.apache.sshd.common.io.nio2.Nio2ServiceFactoryFactory { public <init>(); }
-keepclassmembers class org.apache.sshd.common.SshConstants { public static final <fields>; }
# Only UserAuthPublicKeyFactory is registered. Android has no Kerberos/GSS.
-dontwarn org.ietf.jgss.**
