import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
}

// Only the public certificate fingerprint belongs in source control.
val releaseCertificate = "66639898fd23df0fffc17028065fbb6116b333f75dbe7a08856b8561c4f7d26c"
val signingDirectory = providers.environmentVariable("LOCALAPPDATA").orNull
    ?.let { file(it).resolve("RepoVault/Signing") }

android {
    namespace = "dev.repovault"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "dev.repovault"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    val releaseIdentity = signingDirectory?.takeIf { it.exists() }?.let { directory ->
        val keystore = directory.resolve("repovault-release.p12")
        val encryptedPassword = directory.resolve("password.dpapi")
        check(keystore.isFile && encryptedPassword.isFile) {
            "Incomplete RepoVault signing setup. Restore the original keystore and password."
        }
        // Read DPAPI output through a private pipe. No secret in command arguments or Gradle properties.
        val process = providers.exec {
            isIgnoreExitValue = true
            val windows = System.getenv("SystemRoot")
            commandLine("$windows/System32/WindowsPowerShell/v1.0/powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                """
                ${'$'}env:PSModulePath = ${'$'}PSHOME + '\Modules'
                ${'$'}ErrorActionPreference = 'Stop'
                ${'$'}file = Join-Path ${'$'}env:LOCALAPPDATA 'RepoVault\Signing\password.dpapi'
                ${'$'}secret = Get-Content -LiteralPath ${'$'}file | ConvertTo-SecureString
                [Console]::Write([System.Net.NetworkCredential]::new('', ${'$'}secret).Password)
                """.trimIndent().lines().joinToString("; "))
        }
        check(process.result.get().exitValue == 0) {
            "Unable to unlock the RepoVault signing key. Use the original Windows account or restore the backup."
        }
        val password = process.standardOutput.asText.get()
        val alias = "repovault-release"
        val store = KeyStore.getInstance("PKCS12")
        keystore.inputStream().use { store.load(it, password.toCharArray()) }
        check(store.isKeyEntry(alias)) { "RepoVault signing key is missing." }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(store.getCertificate(alias).encoded).joinToString("") { "%02x".format(it) }
        check(fingerprint == releaseCertificate) {
            "Unexpected RepoVault signing certificate. Restore the original release key."
        }
        signingConfigs.create("release") {
            storeFile = keystore
            storeType = "PKCS12"
            storePassword = password
            keyAlias = alias
            keyPassword = password
        }
    }
    buildTypes {
        release {
            signingConfig = releaseIdentity
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging.resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "META-INF/versions/*/OSGI-INF/**")
}
// Android ends the supplied Inflater when closing a packed object's stream.
// JGit 5.13 normally resets it for reuse. Retire this cursor's inflater instead.
abstract class AndroidPackCursor : AsmClassVisitorFactory<InstrumentationParameters.None> {
    override fun isInstrumentable(classData: ClassData) =
        classData.className == "org.eclipse.jgit.internal.storage.file.WindowCursor"

    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor =
        object : ClassVisitor(Opcodes.ASM9, nextClassVisitor) {
            override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?,
                                     exceptions: Array<out String>?): MethodVisitor {
                val next = super.visitMethod(access, name, descriptor, signature, exceptions)
                if (name != "close" || descriptor != "()V") return next
                return object : MethodVisitor(Opcodes.ASM9, next) {
                    override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
                        val release = opcode == Opcodes.INVOKESTATIC && owner == "org/eclipse/jgit/lib/InflaterCache" &&
                            name == "release" && descriptor == "(Ljava/util/zip/Inflater;)V"
                        super.visitMethodInsn(opcode, if (release) "dev/repovault/PackInflaters" else owner,
                            name, descriptor, isInterface)
                    }
                }
            }
        }
}

androidComponents.onVariants { variant ->
    variant.instrumentation.transformClassesWith(AndroidPackCursor::class.java, InstrumentationScope.ALL) {}
}

dependencies {
    implementation(platform(libs.bom))
    implementation(libs.material)
    implementation(libs.icons)
    implementation(libs.activity)
    implementation(libs.navigation)
    implementation(libs.lifecycle)
    implementation(libs.preferences)
    implementation(libs.browser)
    implementation(libs.core)
    implementation(libs.coroutines)
    implementation(libs.jgit)
    implementation(libs.nop)
    implementation(libs.coil)
    implementation(libs.gif)
    implementation(libs.svg)
    implementation(libs.network)
    implementation(libs.markdown)
    implementation(libs.images)
    implementation(libs.code)
    implementation(libs.highlights)
    testImplementation(libs.junit)
}
