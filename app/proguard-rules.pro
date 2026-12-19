-keep class org.eclipse.jgit.** { *; }
-keep class org.slf4j.** { *; }
-dontwarn java.awt.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
# Desktop-only JMX and aggressive GC metrics are disabled in RepoVault.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-dontwarn javax.management.**
