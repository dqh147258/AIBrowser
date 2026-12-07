import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import java.security.MessageDigest
import javax.inject.Inject
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

check(libs.versions.gecko.get() == "161.0.20261130185826") {
    "Review the GeckoView URI logging patch before changing the pinned GeckoView version."
}

val supportedAbis = setOf("arm64-v8a", "x86_64")
val selectedAbis = providers.gradleProperty("aibrowser.abis")
    .map { value -> value.split(',').map(String::trim).toSet() }
    .getOrElse(supportedAbis)
require(selectedAbis.isNotEmpty() && supportedAbis.containsAll(selectedAbis)) {
    "Set aibrowser.abis to arm64-v8a, x86_64, or both."
}

val releaseStore = providers.environmentVariable("AIBROWSER_SIGNING_STORE_FILE")
val releaseStorePassword = providers.environmentVariable("AIBROWSER_SIGNING_STORE_PASSWORD")
val releaseKeyAlias = providers.environmentVariable("AIBROWSER_SIGNING_KEY_ALIAS")
val releaseKeyPassword = providers.environmentVariable("AIBROWSER_SIGNING_KEY_PASSWORD")

android {
    namespace = "app.aibrowser"
    ndkVersion = "27.2.12479018"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // GeckoView 161 declares a minimum compile SDK of 37.2 in its AAR metadata.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.aibrowser"
        minSdk = 29
        targetSdk = 37
        versionCode = 7
        versionName = "0.1.6"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += selectedAbis }
    }

    buildFeatures {
        aidl = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    if (releaseStore.isPresent) {
        signingConfigs.create("release") {
            storeFile = file(releaseStore.get())
            storePassword = releaseStorePassword.get()
            keyAlias = releaseKeyAlias.get()
            keyPassword = releaseKeyPassword.get()
        }
    }

    buildTypes {
        release { signingConfig = signingConfigs.findByName("release") }
        create("qa") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.coroutines.android)
    implementation(libs.gson)
    implementation(libs.httpcore)
    implementation(libs.zxing)
    implementation(libs.qrScanner)
    implementation(libs.geckoview)
    val xray = libs.xray.get()
    implementation("${xray.module}:${xray.versionConstraint.requiredVersion}@aar")
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}

@DisableCachingByDefault(because = "Verifies inputs without producing outputs")
abstract class VerifyRoutingAssets : DefaultTask() {
    @get:InputDirectory
    abstract val assets: DirectoryProperty

    @get:Input
    abstract val checksums: MapProperty<String, String>

    @TaskAction
    fun verify() {
        val directory = assets.get()
        checksums.get().forEach { (name, expected) ->
            val asset = directory.file(name).asFile
            check(asset.isFile) { "Missing pinned routing asset $name" }
            val digest = MessageDigest.getInstance("SHA-256")
            asset.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                var count = input.read(buffer)
                while (count != -1) {
                    digest.update(buffer, 0, count)
                    count = input.read(buffer)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(expected == actual) { "Routing asset $name SHA-256 mismatch. Expected $expected, actual $actual" }
        }
    }
}

val verifyRoutingAssets = tasks.register<VerifyRoutingAssets>("verifyRoutingAssets") {
    assets.set(layout.projectDirectory.dir("src/main/assets"))
    checksums.put("routing/custom_routing_white", "ca2b9d02b2c1fdff704b54f3d557efd3fc3a289cfb77c53104877941006b0cd0")
    checksums.put("geoip.dat", "00e3003d790c8e28cc5a177d296226dc0f630c296382abd00e6222064ecdc5a0")
    checksums.put("geosite.dat", "74b9bfa22098c8a248e20870cf7f2a720d30e6fb778a93a9dfeb57ddd2b2c450")
}

tasks.named("preBuild") { dependsOn(verifyRoutingAssets) }

@DisableCachingByDefault(because = "Copies local license files")
abstract class BundleLicenses @Inject constructor(
    private val fileSystem: FileSystemOperations,
) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licensesDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun bundle() {
        fileSystem.sync {
            from(licensesDirectory) { into("licenses") }
            into(outputDirectory)
        }
    }
}

// The pinned GeckoView release logs full page URIs in three event delegates.
abstract class GeckoUriLogFilter : AsmClassVisitorFactory<InstrumentationParameters.None> {
    private fun delegate(className: String): String? = when (className) {
        "org.mozilla.geckoview.GeckoSession\$4" -> "NavigationDelegate"
        "org.mozilla.geckoview.GeckoSession\$7" -> "ContentDelegate"
        "org.mozilla.geckoview.GeckoSession\$8" -> "ProgressDelegate"
        else -> null
    }

    override fun isInstrumentable(classData: ClassData): Boolean = delegate(classData.className) != null

    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor {
        val className = classContext.currentClassData.className
        val delegateName = requireNotNull(delegate(className))
        val descriptor = "(Lorg/mozilla/geckoview/GeckoSession\$$delegateName;Ljava/lang/String;" +
            "Lorg/mozilla/gecko/util/GeckoBundle;Lorg/mozilla/gecko/util/EventCallback;)V"
        val api = instrumentationContext.apiVersion.get()
        return object : ClassVisitor(api, nextClassVisitor) {
            private var suppressed = 0

            override fun visitMethod(
                access: Int,
                name: String,
                methodDescriptor: String,
                signature: String?,
                exceptions: Array<out String>?,
            ): MethodVisitor {
                val method = super.visitMethod(access, name, methodDescriptor, signature, exceptions)
                if (name != "handleMessage" || methodDescriptor != descriptor) return method
                return object : MethodVisitor(api, method) {
                    override fun visitMethodInsn(
                        opcode: Int,
                        owner: String,
                        name: String,
                        callDescriptor: String,
                        isInterface: Boolean,
                    ) {
                        if (opcode == Opcodes.INVOKESTATIC && owner == "android/util/Log" && name == "d" &&
                            callDescriptor == "(Ljava/lang/String;Ljava/lang/String;)I"
                        ) {
                            // Discard the tag and message, and preserve the integer result on the stack.
                            super.visitInsn(Opcodes.POP2)
                            super.visitInsn(Opcodes.ICONST_0)
                            suppressed++
                        } else {
                            super.visitMethodInsn(opcode, owner, name, callDescriptor, isInterface)
                        }
                    }
                }
            }

            override fun visitEnd() {
                check(suppressed == 1) { "Expected one GeckoView URI log call in $className, found $suppressed" }
                super.visitEnd()
            }
        }
    }
}

androidComponents.onVariants { variant ->
    variant.instrumentation.transformClassesWith(GeckoUriLogFilter::class.java, InstrumentationScope.ALL) {}
    val variantName = variant.name.replaceFirstChar { it.uppercaseChar() }
    val bundleLicenses = tasks.register<BundleLicenses>("bundle${variantName}Licenses") {
        licensesDirectory.set(rootProject.layout.projectDirectory.dir("licenses"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(bundleLicenses, BundleLicenses::outputDirectory)
}
