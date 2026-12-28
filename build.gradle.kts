import de.connect2x.conventions.*
import org.gradle.internal.extensions.stdlib.capitalized
import org.gradle.nativeplatform.platform.internal.DefaultArchitecture
import org.gradle.nativeplatform.platform.internal.DefaultNativePlatform
import org.gradle.nativeplatform.platform.internal.DefaultOperatingSystem
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.internal.ensureParentDirsCreated
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path

plugins {
    alias(sharedLibs.plugins.kotlin.multiplatform)
    alias(sharedLibs.plugins.android.application)
    alias(sharedLibs.plugins.compose.multiplatform)
    alias(sharedLibs.plugins.compose.compiler)
    alias(sharedLibs.plugins.aboutLibraries.plugin)
    alias(libs.plugins.download.plugin)
    alias(sharedLibs.plugins.c2xConventions)
    alias(sharedLibs.plugins.google.services)
    de.connect2x.tammy.plugins.flatpak
}

configureJava(sharedLibs.versions.targetJvm)

val appVersion = libs.versions.appVersion.get()
val appPublishedVersion = libs.versions.appPublishedVersion.get()
if (CI.isRelease)
    require(appVersion == appPublishedVersion) {
        "when creating a release, the appVersion ($appVersion) must the same as the appPublishedVersion($appPublishedVersion)"
    }

val appSuffixedVersion = withVersionSuffix(libs.versions.appVersion)
// withVersionSuffix strips everything after the first '-' of CI_COMMIT_TAG, which drops the
// "-tacit.N" release suffix; the displayed/BuildConfig version keeps it.
val tacitVersion: String =
    System.getenv("CI_COMMIT_TAG")?.takeIf { CI.isRelease && it.isNotBlank() }?.removePrefix("v")
        ?: appSuffixedVersion
val appName = "Tacit"
val appId = "org.fuchss.matrix.tacit"
val appHomepage = "https://fuchss.org/projects/tacit"

fun String.substringAfterMarkdownFrontMatter(): String {
    return this.substringAfter("---").substringAfter("---")
}

val privacyInfoGerman =
    file("website/content/privacy.de-DE.md").readText().substringAfterMarkdownFrontMatter()
val privacyInfoEnglish =
    file("website/content/privacy.en-US.md").readText().substringAfterMarkdownFrontMatter()

val imprintGerman =
    file("website/content/imprint.de-DE.md").readText().substringAfterMarkdownFrontMatter()
val imprintEnglish =
    file("website/content/imprint.en-US.md").readText().substringAfterMarkdownFrontMatter()

group = "org.fuchss.matrix"
version = appSuffixedVersion

val distributionDir: Provider<Directory> =
    compose.desktop.nativeApplication.distributions.outputBaseDir.map { it.dir("main-release") }

val webDistributionDir: Provider<Directory> = project.layout.buildDirectory.dir("dist")
val appDistributionDir: Provider<Directory> = distributionDir.map { it.dir("app") }

val os: DefaultOperatingSystem = DefaultNativePlatform.getCurrentOperatingSystem()
val arch: DefaultArchitecture =
    DefaultArchitecture(DefaultNativePlatform.getCurrentArchitecture().name)

enum class BuildFlavor { PROD, DEV }

val buildFlavor =
    BuildFlavor.valueOf(System.getenv("TAMMY_BUILD_FLAVOR") ?: if (CI.isCI) "PROD" else "DEV")

registerMultiplatformLicensesTasks { licenseTask, target, variant ->
    // TODO: move this into c2x-conventions eventually
    val targetName = target.targetName
    val licenseFile = licenseTask.flatMap { it.outputFile }
    val appId = appId
    val tacitVersion = tacitVersion
    val buildFlavor = buildFlavor
    val appName = appName
    val appHomepage = appHomepage
    val imprintGerman = imprintGerman
    val imprintEnglish = imprintEnglish
    val privacyInfoGerman = privacyInfoGerman
    val privacyInfoEnglish = privacyInfoEnglish
    val buildConfigTask =
        tasks.register("generateBuildConfig${targetName.capitalized()}${variant.capitalized()}") {
            dependsOn(licenseTask)
            group = "build config"
            // Regenerate when the version or flavor changes (e.g. a different CI_COMMIT_TAG), not only on license changes.
            inputs.property("version", tacitVersion)
            inputs.property("flavor", buildFlavor.name)
            val generatedSrc =
                layout.buildDirectory.dir("generatedSrc/${targetName}Main/kotlin")
            doLast {
                val outputFile = generatedSrc.get()
                    .dir(appId.replace(".", "/"))
                    .file("BuildConfig.kt")
                val quotes = "\"\"\""
                val licencesString = licenseFile.get().asFile.readText()
                    .replace("$", "\${'$'}")
                    .replace(quotes, "")

                val buildConfigString =
                    """
            package $appId

            actual val BuildConfig: CommonBuildConfig = object : CommonBuildConfig {
                override val version: String = "$tacitVersion"
                override val flavor: Flavor = Flavor.valueOf("$buildFlavor")
                override val appName: String = "$appName"
                override val appId: String = "$appId"
                override val oAuth2ClientUrl: String = "$appHomepage"
                override val licenses: String = $quotes$licencesString$quotes
                override val privacyInfoEnglish: String = $quotes$privacyInfoEnglish$quotes
                override val privacyInfoGerman: String = $quotes$privacyInfoGerman$quotes
                override val imprintEnglish: String = $quotes$imprintEnglish$quotes
                override val imprintGerman: String = $quotes$imprintGerman$quotes
            }
        """.trimIndent()
                outputFile.asFile.apply {
                    ensureParentDirsCreated()
                    createNewFile()
                    writeText(buildConfigString)
                }
            }
            outputs.dirs(generatedSrc)
        }
    kotlin.sourceSets.named("${targetName}Main") {
        kotlin.srcDir(buildConfigTask.map { it.outputs })
    }
}

kotlin {
    defaultCompilerOptions()
    withAndroid(minSdk = libs.versions.androidMinSdk)
    withJvm()
    withWeb {
        withBrowser {
            commonWebpackConfig {
                showProgress = true
            }
            runTask {
                mainOutputFileName.set("$appId.js")
            }
            webpackTask {
                mainOutputFileName.set("$appId.js")
            }
        }
        binaries.executable()
        useEsModules()
    }
    withIos {
        binaries.framework {
            export(sharedLibs.essenty.lifecycle)
            export(libs.trixnity.messenger.compose.view)
            baseName = "TammyUI"
            isStatic = true
        }
    }
    applyDefaultHierarchyTemplate()
    sourceSets {
        all {
            languageSettings.optIn("kotlin.RequiresOptIn")
        }
        commonMain {
            dependencies {
                api(libs.trixnity.messenger.compose.view)
                implementation(libs.trixnity.messenger)
                implementation(libs.trixnity.messenger.compose.view.typography.nunito)
                implementation(sharedLibs.compose.resources)
                implementation(sharedLibs.lognity.core)
                implementation(sharedLibs.lognity.config)
                implementation(sharedLibs.lognity.core.config)
                implementation(libs.okio.fakefilesystem) // for iOS, shared code needs to be located here
            }
            //kotlin.srcDir(buildConfigGenerator.map { it.outputs })
        }
        jvmMain {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(sharedLibs.kotlinx.coroutines.swing)
                implementation("com.vdurmont:emoji-java:5.1.1")
                // Linux tray (StatusNotifierItem + dbusmenu) and update notifications over the session bus
                implementation(libs.dbus.java.core)
                implementation(libs.dbus.java.transport.native.unixsocket)
            }
        }
        iosMain {
            dependencies {
                api(sharedLibs.essenty.lifecycle) // Needed for export as iOS framework
                implementation(libs.trixnity.messenger.notification.apns)
            }
        }
        androidMain {
            dependencies {
                implementation(libs.trixnity.messenger.notification.unifiedpush)
            }
        }

        webMain {
            dependencies {
                implementation(npm("copy-webpack-plugin", libs.versions.copyWebpackPlugin.get()))
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
                implementation(sharedLibs.compose.uiTest)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.testcontainers) // README screenshot generator (tuwunel homeserver in Docker)
            }
        }
        androidInstrumentedTest {
            dependsOn(commonTest.get())
        }
    }
}

// README screenshot generator (src/jvmTest/.../readmeshots): boots a real homeserver in Docker and drives the
// real desktop UI, so it takes minutes and must never run as part of `jvmTest`/`check`. Opt in explicitly with
// `./gradlew generateReadmeScreenshots` (or `scripts/screenshots.sh`).
val readmeScreenshotsClassPattern = "org/fuchss/matrix/tacit/readmeshots/**"
tasks.named<Test>("jvmTest") {
    exclude(readmeScreenshotsClassPattern)
    failOnNoDiscoveredTests = false // the generator is currently the only class in jvmTest
}
val generateReadmeScreenshots by tasks.registering(Test::class) {
    group = "documentation"
    description = "Regenerates the README screenshots in .images/ against a throwaway tuwunel homeserver (requires Docker)."
    val jvmTestTask = tasks.named<Test>("jvmTest").get()
    testClassesDirs = jvmTestTask.testClassesDirs
    classpath = jvmTestTask.classpath
    include(readmeScreenshotsClassPattern)
    outputs.upToDateWhen { false }
    maxHeapSize = "4g"
    systemProperty("tacit.readmeScreenshots.outputDir", layout.projectDirectory.dir(".images").asFile.absolutePath)
    // `-PreadmeScreenshots=update,about` rewrites only those PNGs (the whole scenario still runs)
    providers.gradleProperty("readmeScreenshots").orNull?.let { systemProperty("tacit.readmeScreenshots.only", it) }
    testLogging {
        showStandardStreams = true
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Interactive demo (src/jvmTest/.../readmeshots/DemoApp.kt): the real desktop app, logged in as `tacit` against the same
// seeded throwaway homeserver (requires Docker). Run with `./gradlew runDemo`.
val runDemo by tasks.registering(JavaExec::class) {
    group = "application"
    description = "Starts Tacit interactively against a seeded throwaway demo homeserver (requires Docker)."
    val jvmTestTask = tasks.named<Test>("jvmTest").get()
    classpath = jvmTestTask.classpath + files(jvmTestTask.testClassesDirs)
    mainClass.set("org.fuchss.matrix.tacit.readmeshots.DemoAppKt")
    maxHeapSize = "4g"
    if (org.gradle.internal.os.OperatingSystem.current().isMacOsX) jvmArgs("-Xdock:name=Tacit Demo")
    standardInput = System.`in`
}

dependencies {
    androidTestImplementation(libs.screengrab)
    androidTestImplementation(sharedLibs.compose.uiTestJunit4)
    debugImplementation(sharedLibs.compose.uiTestManifest)
}

compose {
    desktop {
        application {
            mainClass = "$appId.Main"
            jvmArgs("-Xmx2G")

            buildTypes.release.proguard {
                isEnabled.set(false) // TODO
            }
            nativeDistributions {
                modules("java.net.http", "java.sql", "java.naming", "jdk.accessibility")
                targetFormats(
                    // TargetFormat.Exe, // no deeplink support
                    // TargetFormat.Msi, // no deeplink support
                    TargetFormat.Dmg,
                    // TargetFormat.Pkg, // signing problems
                    // TargetFormat.Deb, // no deeplink support
                    // TargetFormat.Rpm, // no deeplink support
                )
                packageName = appName
                packageVersion = appVersion

                linux {
                    iconFile.set(project.file("src/jvmMain/resources/logo.png"))
                    // jdk.unsupported: sun.misc.Unsafe for the AWT app class name workaround (CMP-3308) in TacitDesktopApp
                    modules("jdk.security.auth", "jdk.unsupported")
                }
                windows {
                    menu = true
                    iconFile.set(project.file("src/jvmMain/resources/logo.ico"))
                    upgradeUuid = "8D41E87A-4F88-41A3-BAD9-9D4E8279B7E9"
                }
                macOS {
                    val appleKeychainFile = file("apple_keychain.keychain")
                    if (appleKeychainFile.exists()) {
                        bundleID = appId
                        signing {
                            sign.set(true)
                            keychain.set("apple_keychain.keychain")
                            identity.set("connect2x GmbH")
                        }
                        notarization {
                            teamID.set(System.getenv("APPLE_TEAM_ID"))
                            appleID.set(System.getenv("APPLE_ID"))
                            password.set(System.getenv("APPLE_NOTARIZATION_PASSWORD"))
                        }
                    }
                    iconFile.set(project.file("src/jvmMain/resources/logo.icns"))
                    infoPlist {
                        extraKeysRawXml = """
                            <key>CFBundleURLTypes</key>
                              <array>
                                <dict>
                                  <key>CFBundleURLName</key>
                                  <string>$appName</string>
                                  <key>CFBundleURLSchemes</key>
                                  <array>
                                    <string>$appId</string>
                                  </array>
                                </dict>
                              </array>
                        """.trimIndent()
                    }
                }
            }
        }
    }
}

android {
    namespace = appId
    buildFeatures {
        compose = true
    }
    productFlavors {
        flavorDimensions.add("version")

        // This flavor requires the Google Play Services to be available on the target device. Apps built with this
        // configuration can't be published in F-Droid.
        register("googlePlay") {
            dimension = "version"
        }

        // This flavor removes the requirement of Google Play Services to be available on the target device. Apps built
        // with this configuration are intented to be published on F-Droid.
        register("libre") {
            dimension = "version"
        }
    }
    defaultConfig {
        versionCode = System.getenv("CI_PIPELINE_IID")?.toInt() ?: 1
        versionName = appSuffixedVersion
        applicationId = appId

        resValue("string", "app_name", appName)
        resValue("string", "scheme", appId)
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    base {
        archivesName.set(appName)
    }
    signingConfigs {
        create("release") {
            val keystoreFile = file("android_keystore.jks")
            if (keystoreFile.exists()) {
                storeFile = keystoreFile
                storePassword = System.getenv("ANDROID_RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_RELEASE_KEY_ALIAS") ?: "upload"
                keyPassword = System.getenv("ANDROID_RELEASE_KEY_PASSWORD")
            } else {
                storeFile = projectDir.resolve("debug.keystore")
                storePassword = "android"
                keyAlias = "android"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false // TODO
            isShrinkResources = false // TODO
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro"
            )
        }
    }
    packaging {
        resources {
            excludes += "META-INF/versions/9/previous-compilation-data.bin"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}

// This MUST be loaded after the Android extension code because "googlePlayImplementation" is available after the
// Android code was loaded. This inserts the FCM notification provider of Trixnity Messenger into the Google Play
// product flavor source set.
dependencies {
    "googlePlayImplementation"(libs.trixnity.messenger.notification.fcm)
    "googlePlayImplementation"(sharedLibs.firebase.messaging)
}

tasks.register("scanAndroidLibreForNonFreeClasses", Exec::class) {
    group = "verification"
    description = "Scanning the libre APK for non-free components like Google Services"
    dependsOn("assembleLibreDebug")

    val file = layout.buildDirectory.file("outputs/apk/libre/debug/Tammy-libre-debug.apk")
    inputs.file(file).withPropertyName("apkFile")
    commandLine("fdroid", "scanner", file.get().asFile.absolutePath, "-v")

    val outputStream = ByteArrayOutputStream()
    errorOutput = outputStream
    doLast {
        val problemClasses = outputStream.toByteArray().toString(Charsets.UTF_8).split("\n")
            .filter { it.contains("Problem: found class") }
            .map { it.split(": ")[2].replace("found class ", "") }
        if (problemClasses.isNotEmpty()) {
            problemClasses.forEach {
                println("Found problem in $it")
            }

            throw GradleException("F-Droid scanner found ${problemClasses.size} problems")
        }
    }
}

val iosMarketingVersion by tasks.registering {
    group = "build config"
    description = "we need a MARKETING_VERSION for iOS releases that is coming from gradle"

    val generatedSrc = layout.buildDirectory.dir("generatedSrc/")
    doLast {
        val outputFile = generatedSrc.get().file("version.txt")
        outputFile.asFile.apply {
            ensureParentDirsCreated()
            createNewFile()
            writeText(appPublishedVersion)
        }
    }
    outputs.dirs(generatedSrc)
}

val gitLabProjectUrl =
    "${System.getenv("CI_API_V4_URL")}/projects/${System.getenv("CI_PROJECT_ID")}"

data class Distribution(
    val type: String,
    val platform: String,
    val architecture: String,
    val tasks: List<String>,
    val originalFileName: String = "$appName-$appVersion.$type",
) {
    val fileName = "$appName-$platform-$architecture-$appPublishedVersion.$type"

    fun packageRegistryUrl(published: Boolean) =
        "$gitLabProjectUrl/packages/generic/$appName-$platform-$architecture.$type/" +
                "${if (published) appPublishedVersion else appSuffixedVersion}/" +
                if (published) fileName else "$appName-$platform-$architecture-$appSuffixedVersion.$type"
}

val distributions = listOf(
    Distribution(
        "aab", "Android", "googlePlay",
        listOf("bundleGooglePlayRelease"),
        "$appName-googlePlay-release.aab"
    ),
    Distribution(
        "apk", "Android", "googlePlay",
        listOf("assembleGooglePlayRelease"),
        "$appName-googlePlay-release.apk"
    ),
    Distribution(
        "aab", "Android", "libre",
        listOf("bundleLibreRelease"),
        "$appName-libre-release.aab"
    ),
    Distribution(
        "apk", "Android", "libre",
        listOf("assembleLibreRelease"),
        "$appName-libre-release.apk"
    ),
    Distribution(
        "zip", "Linux", "x64",
        listOf("packageReleasePlatformZip")
    ),
    Distribution(
        "dmg", "MacOS", "arm64",
        listOf("packageReleaseDmg", "notarizeReleaseDmg")
    ),
    Distribution(
        "zip", "MacOS", "arm64",
        listOf("packageReleasePlatformZip")
    ),
    Distribution(
        "msix", "Windows", "x64",
        listOf("packageReleaseMsix", "notarizeReleaseMsix")
    ),
    Distribution(
        "zip", "Windows", "x64",
        listOf("packageReleasePlatformZip")
    ),
    Distribution(
        "zip", "Web", "universal",
        listOf("packageReleaseWebZip")
    ),
    Distribution(
        "flatpak", "Linux", "x64",
        listOf("packageReleaseFlatpakBundle"),
    ),
    Distribution(
        "flatpak-sources.zip", "Linux", "x64",
        listOf("packageReleaseFlatpakSources"),
    )
)

// #####################################################################################################################
// mxix
// #####################################################################################################################

val appDescription = "Matrix Messenger Client"
val misxDistribution = distributions.first { it.type == "msix" && it.platform == "Windows" }
val publisherName = "connect2x GmbH"
val publisherCN = "CN=connect2x GmbH, O=connect2x GmbH, L=Dresden, C=DE"

val logoFileName = "logo.png"
val logo44FileName = "logo_44.png"
val logo155FileName = "logo_155.png"

fun String.toMsix() =
    substringBefore("-").split(".").map { it.toInt() }
        .let { (major, minor, patch) -> "$major.0.$minor.$patch" }

val msixDistributionDir: Provider<Directory> =
    distributionDir.map { it.dir("msix").also { it.asFile.mkdirs() } }

val createMsixManifest by tasks.registering {
    doLast {
        appDistributionDir.get().dir(appName).file("AppxManifest.xml").asFile.apply {
            createNewFile()
            writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <Package
                  xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10"
                  xmlns:uap="http://schemas.microsoft.com/appx/manifest/uap/windows10"
                  xmlns:desktop4="http://schemas.microsoft.com/appx/manifest/desktop/windows10/4"
                  xmlns:uap10="http://schemas.microsoft.com/appx/manifest/uap/windows10/10"
                  xmlns:rescap="http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities"
                  IgnorableNamespaces="uap10 rescap">
                  <Identity Name="$appId" Publisher="$publisherCN" Version="${appVersion.toMsix()}" ProcessorArchitecture="x64" />
                  <Properties>
                    <DisplayName>$appName</DisplayName>
                    <PublisherDisplayName>$publisherName</PublisherDisplayName>
                    <Description>$appDescription</Description>
                    <Logo>$logoFileName</Logo>
                    <uap10:PackageIntegrity>
                      <uap10:Content Enforcement="on" />
                    </uap10:PackageIntegrity>
                  </Properties>
                  <Resources>
                    <Resource Language="de-de" />
                  </Resources>
                  <Dependencies>
                    <TargetDeviceFamily Name="Windows.Desktop" MinVersion="10.0.17763.0" MaxVersionTested="10.0.22000.1" />
                  </Dependencies>
                  <Capabilities>
                    <rescap:Capability Name="runFullTrust" />
                  </Capabilities>
                  <Applications>
                    <Application
                      Id="$appId"
                      Executable="$appName.exe"
                      EntryPoint="Windows.FullTrustApplication">
                      <uap:VisualElements DisplayName="$appName" Description="$appDescription"	Square150x150Logo="$logo155FileName"
                         Square44x44Logo="$logo44FileName" BackgroundColor="white" />
                      <Extensions>
                        <uap:Extension Category="windows.protocol">
                          <uap:Protocol Name="$appId" />
                        </uap:Extension>
                      </Extensions>
                    </Application>
                  </Applications>
                </Package>
                """.trimIndent()
            )
        }
    }
    dependsOn("createReleaseDistributable")
    onlyIf { os.isWindows }
}

val copyMsixLogos by tasks.registering(Copy::class) {
    from(projectDir.resolve("src").resolve("jvmMain").resolve("resources")) {
        include(logoFileName, logo44FileName, logo155FileName)
    }
    into(appDistributionDir.get().dir(appName).asFile)
    dependsOn("createReleaseDistributable")
    onlyIf { os.isWindows }
}

val packageReleaseMsix by tasks.registering(Exec::class) {
    group = "compose desktop"
    workingDir(msixDistributionDir)
    executable = "makeappx.exe"
    args(
        "pack",
        "/o", // always overwrite destination
        "/d", appDistributionDir.get().dir(appName).asFile.absolutePath, // source
        "/p", misxDistribution.originalFileName, // destination
    )
    dependsOn("createReleaseDistributable", createMsixManifest, copyMsixLogos)
    onlyIf { os.isWindows }
}

val notarizeReleaseMsix by tasks.registering(Exec::class) {
    group = "compose desktop"
    workingDir(msixDistributionDir)
    executable = "signtool.exe"
    args(
        "sign",
        "/v",
        "/debug",
        "/fd",
        "SHA256",
        "/tr",
        "http://timestamp.acs.microsoft.com",
        "/td",
        "SHA256",
        "/dlib",
        "C:/MicrosoftArtifactSigningClientTools/Azure.CodeSigning.Dlib.dll",
        "/dmdf",
        project.layout.projectDirectory.file("azure_artifact_signing_metadata.json").asFile.absolutePath,
    )
    args(misxDistribution.originalFileName)
    dependsOn(packageReleaseMsix)
    onlyIf { os.isWindows }
}

// #####################################################################################################################
// flatpak
// #####################################################################################################################

flatpak {
    applicationId.set(appId)
    applicationName.set(appName)

    flatpakRemoteName.set("flathub")
    flatpakRemoteLocation.set("https://dl.flathub.org/repo/flathub.flatpakrepo")
    // This is explicitly not in the build directory as this would bloat the cache by about 3GB without
    // actually being able to reuse anything.
    flatpakCacheDirectory.set(layout.projectDirectory.dir(".flatpak-cache"))

    // The map can be generated by running the following step locally
    //   - `flatpak remote-add --user flathub https://dl.flathub.org/repo/flathub.flatpakrepo`
    //   - `flatpak install --user org.freedesktop.Sdk org.freedesktop.Platform`
    //   - `./flatpak/helper.sh`
    //
    // If you are actively using flatpak I would recommend to run this in a fresh docker image
    // so that these results are not influenced by local settings.

    flatpakDependencies.set(
        mapOf(
            "runtime/org.freedesktop.Sdk/x86_64/26.08" to "70c90e913d4355dc4295e354e5ea9e163317782fbbf9795ece52f96079637dce",
            "runtime/org.freedesktop.Platform.GL.default/x86_64/26.08" to "6e13eeacd3ed93efc87c7650b7eceae608b0cf9b755508f93fa855604c0e50f1",
            "runtime/org.freedesktop.Sdk.Locale/x86_64/26.08" to "5ad2efc5ffbda167096839e410e65208212661dfa0a1fa10fd05eb24c90bc919",
            "runtime/org.freedesktop.Platform.codecs-extra/x86_64/26.08-extra" to "489bb3dc0967e14c50213a9b64724fa2ff16e41a592af1191e779979257e8db2",
            "runtime/org.freedesktop.Platform.amd.amf/x86_64/26.08" to "795f3ee9b5658ab88a387ac1695fe9da3e14440f9af011816d9588510771e34f",
            "runtime/org.freedesktop.Platform.GL.default/x86_64/26.08-extra" to "1e76ee77484e8429c4324539f9994133cd1adee577534193e85ebf5055f3242f",
            "runtime/org.freedesktop.Platform/x86_64/26.08" to "55c0997eecae4eeeb6701b6f95c830388eee17280bb4d9e48f5e50368200188b",
            "runtime/org.freedesktop.Platform.Locale/x86_64/26.08" to "557338797c901f501857b534e7b6433289e1183535e2280726acf4557693098c",
        )
    )

    desktopTemplate.set(file("flatpak/app.desktop.tmpl"))
    manifestTemplate.set(file("flatpak/manifest.json.tmpl"))
    metainfoTemplate.set(file("flatpak/metainfo.xml.tmpl"))
    iconsDirectory.set(layout.projectDirectory.dir("flatpak/icons"))

    appDistributionDirectory.set(provider {
        tasks
            .named<AbstractJPackageTask>("createReleaseDistributable")
            .flatMap { it.destinationDir.dir(appName) }
    }.flatMap { it })

    developerName.set(publisherName)
    publishedVersion.set(appVersion)
    homepage.set(appHomepage)
}

val flatpakBundleDistribution =
    distributions.first { it.type == "flatpak" && it.platform == "Linux" }
val packageReleaseFlatpakBundle by tasks.registering {
    group = "compose desktop"

    inputs.file(flatpak.bundleFile)
    outputs.file(distributionDir.map { it.file("${flatpakBundleDistribution.type}/${flatpakBundleDistribution.originalFileName}") })

    doLast {
        val bundle = inputs.files.singleFile
        val target = outputs.files.singleFile

        bundle.copyTo(target, overwrite = true)
    }
}

// The point of this is that one can just import them in the de.connect2x.yml manifest when publishing to flathub
// The archive contains the structure with all files needed for the flatpak, e.g. metainfo, icons, desktop entry, etc. and can just be
// This can be built without any flatpak tooling
val flatpakSourcesDistribution =
    distributions.first { it.type == "flatpak-sources.zip" && it.platform == "Linux" }
val packageReleaseFlatpakSources by tasks.registering {
    group = "compose desktop"

    inputs.file(flatpak.sourcesZip)
    outputs.file(distributionDir.map { it.file("${flatpakSourcesDistribution.type}/${flatpakSourcesDistribution.originalFileName}") })

    doLast {
        val bundle = inputs.files.singleFile
        val target = outputs.files.singleFile

        bundle.copyTo(target, overwrite = true)
    }
}


// #####################################################################################################################
// upload to package registry
// #####################################################################################################################

fun uploadToPackageRegistry(filePath: Path, distribution: Distribution) {
    val httpClient = HttpClient.newHttpClient()
    val request = HttpRequest.newBuilder()
        .uri(URI.create(distribution.packageRegistryUrl(false)))
        .header("Content-Type", "application/octet-stream")
        .headers("JOB-TOKEN", System.getenv("CI_JOB_TOKEN"))
        .PUT(HttpRequest.BodyPublishers.ofFile(filePath))
        .build()
    httpClient.send(request, HttpResponse.BodyHandlers.ofString())
}

fun uploadDistributableToPackageRegistry(distribution: Distribution) {
    uploadToPackageRegistry(
        distributionDir.get()
            .file("${distribution.type}/${distribution.originalFileName}").asFile.toPath(),
        distribution,
    )
}

val platformName: String = when {
    os.isLinux -> "Linux"
    os.isMacOsX -> "MacOS"
    os.isWindows -> "Windows"
    else -> throw IllegalStateException("${os.name} is not supported")
}
val architectureName: String = when {
    arch.isAmd64 -> "x64"
    arch.isArm64 -> "arm64"
    else -> throw IllegalStateException("${arch.name} is not supported")
}

val platformZipDistribution =
    distributions.first { it.type == "zip" && it.platform == platformName && it.architecture == architectureName }
val zipDistributionDir = distributionDir.map { it.dir("zip").also { it.asFile.mkdirs() } }

val packageReleasePlatformZip by tasks.registering(Zip::class) {
    group = "compose desktop"
    from(appDistributionDir)
    // Gradle 9 archives default to 0644 files, which made bin/Tacit and jspawnhelper non-executable after unzipping.
    useFileSystemPermissions()

    archiveFileName.set(platformZipDistribution.originalFileName)
    destinationDirectory.set(zipDistributionDir)
    dependsOn.addAll(
        listOf(
            "createReleaseDistributable",
            copyMsixLogos
        )
    )// copyMsixLogos because of implicit dependency
}

val webZipDistribution = distributions.first { it.type == "zip" && it.platform == "Web" }

val packageReleaseWebZip by tasks.registering(Zip::class) {
    group = "compose desktop"
    from(webDistributionDir.map { it.dir("composeWebCompatibility/productionExecutable") })
    archiveFileName.set(webZipDistribution.originalFileName)
    destinationDirectory.set(zipDistributionDir)
    dependsOn.add("composeCompatibilityBrowserDistribution")
}

val uploadWebZipDistributable by tasks.registering {
    group = "release"
    doLast {
        uploadDistributableToPackageRegistry(webZipDistribution)
    }
    dependsOn.addAll(webZipDistribution.tasks)
}

val uploadPlatformDistributable by tasks.registering {
    group = "release"
    val thisDistributions =
        distributions.filter { it.platform == platformName && it.architecture == architectureName }
    doLast {
        thisDistributions.forEach {
            uploadDistributableToPackageRegistry(it)
        }
    }
    dependsOn.addAll(thisDistributions.flatMap { it.tasks.toList() })
}

val uploadAndroidDistributable by tasks.registering {
    group = "release"
    val aabDistributions = distributions.filter { it.type == "aab" && it.platform == "Android" }
    val apkDistributions = distributions.filter { it.type == "apk" && it.platform == "Android" }
    doLast {
        for (distribution in aabDistributions) {
            val path =
                "outputs/bundle/${distribution.architecture}Release/${distribution.originalFileName}"
            uploadToPackageRegistry(
                layout.buildDirectory.get().file(path).asFile.toPath(),
                distribution
            )
        }
        for (distribution in apkDistributions) {
            val path =
                "outputs/apk/${distribution.architecture}/release/${distribution.originalFileName}"
            uploadToPackageRegistry(
                layout.buildDirectory.get().file(path).asFile.toPath(),
                distribution
            )
        }
    }
    dependsOn.addAll(aabDistributions.flatMap { it.tasks })
    dependsOn.addAll(apkDistributions.flatMap { it.tasks })
}

// #####################################################################################################################
// release
// #####################################################################################################################

val createWebsiteDownloadLinks by tasks.registering {
    doLast {
        fun links(distribution: Distribution) =
            "$appName${distribution.platform}${distribution.architecture}${distribution.type}: " +
                    distribution.packageRegistryUrl(true)

        layout.projectDirectory.asFile
            .resolve("website")
            .resolve("config")
            .resolve("_default").also { it.mkdirs() }
            .resolve("params.yaml")
            .apply {
                createNewFile()
                writeText("downloads:\r\n  " + distributions.joinToString("\r\n  ") { links(it) })
            }
    }
}

fun createWebsiteMsixAppinstaller(architecture: String) {
    val websiteBaseUrl = "https://tammy.connect2x.de"
    val appinstallerFileName = "$appName-Windows-$architecture.appinstaller"
    val msixDistribution =
        distributions.first { it.platform == "Windows" && it.type == "msix" && it.architecture == architecture }
    val uri = msixDistribution.packageRegistryUrl(true)
    layout.projectDirectory.asFile
        .resolve("website")
        .resolve("static").also { it.mkdirs() }
        .resolve(appinstallerFileName)
        .apply {
            createNewFile()
            writeText(
                """
                        <?xml version="1.0" encoding="utf-8"?>
                        <AppInstaller
                            xmlns="http://schemas.microsoft.com/appx/appinstaller/2018"
                            Version="${appPublishedVersion.toMsix()}"
                            Uri="$websiteBaseUrl/$appinstallerFileName">
                            <MainPackage
                                Name="$appId"
                                Publisher="$publisherCN"
                                Version="${appPublishedVersion.toMsix()}"
                                ProcessorArchitecture="x64"
                                Uri="$uri" />
                            <UpdateSettings>
                                <OnLaunch 
                                    HoursBetweenUpdateChecks="12"
                                    UpdateBlocksActivation="true"
                                    ShowPrompt="true" />
                                <ForceUpdateFromAnyVersion>false</ForceUpdateFromAnyVersion>
                                <AutomaticBackgroundTask />
                            </UpdateSettings>
                        </AppInstaller>
                """.trimIndent()
            )
        }
}

val createWebsiteMsixX64Appinstaller by tasks.registering {
    doLast {
        createWebsiteMsixAppinstaller("x64")
    }
}

val createWebsiteFastlaneMetadata by tasks.registering(Copy::class) {
    from(layout.projectDirectory.dir("fastlane").dir("metadata"))
    into(
        layout.projectDirectory.asFile
            .resolve("website")
            .resolve("static").also { it.mkdirs() }
            .resolve("fastlane").resolve("metadata").also { it.mkdirs() }
    )
}

val prepareWebsite by tasks.registering {
    group = "release"
    dependsOn(
        createWebsiteDownloadLinks,
        createWebsiteMsixX64Appinstaller,
        createWebsiteFastlaneMetadata
    )
}

val createGitLabRelease by tasks.registering {
    group = "release"
    doLast {
        fun assetsLinkJson(distribution: Distribution) =
            """
                {
                    "name": "${distribution.fileName}",
                    "url": "${distribution.packageRegistryUrl(true)}"
                }
            """.trimIndent()


        val httpClient = HttpClient.newHttpClient()
        val request = HttpRequest.newBuilder()
            .uri(URI.create("$gitLabProjectUrl/releases"))
            .header("Content-Type", "application/json")
            .headers("JOB-TOKEN", System.getenv("CI_JOB_TOKEN"))
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    """
                        {
                            "name": "$appPublishedVersion",
                            "tag_name": "v$appPublishedVersion",
                            "assets": {
                                "links": [
                                    ${distributions.joinToString(",") { assetsLinkJson(it) }}
                                ]
                            }
                        }
                    """.trimIndent()
                )
            )
            .build()
        httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }
}