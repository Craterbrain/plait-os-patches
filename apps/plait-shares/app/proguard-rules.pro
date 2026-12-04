# smbj: its event bus (mbassador) finds @Handler methods by reflection; packets and messages are built by reflection
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-keep class com.rapid7.client.dcerpc.** { *; }
# Bouncy Castle: MD4 / AES-CMAC / AES-CCM for NTLM and SMB 3 signing and encryption
-keep class org.bouncycastle.crypto.** { *; }
-keep class org.bouncycastle.jcajce.provider.digest.** { *; }
-dontwarn javax.**
-dontwarn org.slf4j.**
-dontwarn org.ietf.jgss.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn org.checkerframework.**
-dontwarn java.lang.management.**
-dontwarn sun.**
# dcerpc throws java.rmi.(Un)MarshalException on replies it cannot parse; Android has no java.rmi, and the
# share listing is run inside runCatching (falls back to typing the share name)
-dontwarn java.rmi.**
# sshj: ciphers, key exchanges and signatures are found by name; Bouncy Castle's PKIX for keys
-keep class net.schmizz.** { *; }
-keep class com.hierynomus.sshj.** { *; }
-keep class org.bouncycastle.jcajce.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.pqc.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn net.i2p.crypto.eddsa.**
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
