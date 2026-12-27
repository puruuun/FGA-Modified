import com.android.build.api.artifact.SingleArtifact
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    id("kotlin-parcelize")
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

abstract class CopyLicenseAsset : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val licenseFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            from(licenseFile)
            into(outputDir)
        }
    }
}

val copyLicenseAsset = tasks.register<CopyLicenseAsset>("copyLicenseAsset") {
    description = "Copies the repository LICENSE into the generated APK assets."
    licenseFile.set(rootProject.layout.projectDirectory.file("LICENSE"))
    outputDir.set(layout.buildDirectory.dir("generated/licenseAssets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            copyLicenseAsset,
            CopyLicenseAsset::outputDir,
        )
    }
}

// docs/agents/rust-native.md, docs/design/0026-rust-score-reader-release.md
val nativeSwitch: Boolean? = when (val raw = providers.gradleProperty("fga.native").orNull) {
    null -> null
    "true" -> true
    "false" -> false
    else -> throw GradleException("-Pfga.native must be true or false, got '$raw'")
}
val engineBuildTypes = setOf("beta", "rust")
fun carriesEngine(buildType: String?): Boolean = nativeSwitch ?: (buildType in engineBuildTypes)
// docs/agents/rust-native.md
val engineRegistered = nativeSwitch != false
val shippedAbis = listOf("armeabi-v7a", "arm64-v8a")
// #535
val nativeOrtEnabled = providers.gradleProperty("fga.native.ort").orNull == "true"
if (nativeOrtEnabled && nativeSwitch != true) {
    throw GradleException("-Pfga.native.ort=true only works together with -Pfga.native=true")
}
// #549, docs/agents/rust-native.md
val nativeThreadsEnabled = providers.gradleProperty("fga.native.threads").orNull == "true"
if (nativeThreadsEnabled && nativeSwitch != true) {
    throw GradleException("-Pfga.native.threads=true only works together with -Pfga.native=true")
}
// docs/agents/rust-native.md
val nativeCryptoEnabled = providers.gradleProperty("fga.native.crypto").orNull == "true"
if (nativeCryptoEnabled && nativeSwitch != true) {
    throw GradleException("-Pfga.native.crypto=true only works together with -Pfga.native=true")
}
fun cargoFeatures(vararg features: String): List<String> {
    val wanted = features.toList() +
        (if (nativeThreadsEnabled) listOf("tract-threads") else emptyList()) +
        (if (nativeCryptoEnabled) listOf("crypto-probes") else emptyList())
    return if (wanted.isEmpty()) emptyList() else listOf("--features", wanted.joinToString(","))
}

// docs/agents/rust-native.md
fun cargoExecutable(): String {
    val homeCargo =
        File(System.getProperty("user.home"), ".cargo/bin/" + if (File.separatorChar == '\\') "cargo.exe" else "cargo")
    return if (homeCargo.isFile) homeCargo.path else "cargo"
}

// docs/agents/rust-native.md
abstract class CargoNdkBuild : DefaultTask() {
    @get:Input
    abstract val cargo: Property<String>

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val platform: Property<Int>

    @get:Input
    abstract val cargoArguments: ListProperty<String>

    @get:Input
    abstract val extraEnvironment: MapProperty<String, String>

    @get:Input
    @get:Optional
    abstract val ndkHome: Property<String>

    @get:Input
    abstract val sdkDirectory: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeSources: ConfigurableFileCollection

    @get:Internal
    abstract val workspace: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @get:Inject
    abstract val files: FileSystemOperations

    @get:Input
    val ndk: String
        get() {
            val dir = resolveNdk()
            return "${dir.path} ${NdkLocator.revision(dir)}"
        }

    private fun resolveNdk(): File {
        ndkHome.orNull?.let { explicit ->
            val dir = File(explicit)
            if (!File(dir, "source.properties").isFile) {
                throw GradleException("ANDROID_NDK_HOME is $explicit, which holds no NDK (no source.properties)")
            }
            return dir
        }
        val root = File(sdkDirectory.get(), "ndk")
        return NdkLocator.newest(root)
            ?: throw GradleException("No NDK: ANDROID_NDK_HOME is not set and ${root.path} holds none")
    }

    init {
        // docs/agents/rust-native.md
        outputs.upToDateWhen { (it as CargoNdkBuild).unexpectedOutput() == null }
    }

    private fun unexpectedOutput(): String? {
        val out = outputDir.get().asFile
        val found =
            out.walkTopDown().filter { it.isFile }.map { it.relativeTo(out).invariantSeparatorsPath }.sorted().toList()
        val expected = abis.get().map { "$it/libfga_ffi.so" }.sorted()
        return if (found == expected) null else "cargo-ndk left $found in ${out.path}; expected exactly $expected"
    }

    @TaskAction
    fun build() {
        val ndkDir = resolveNdk()
        val out = outputDir.get().asFile
        files.delete { delete(out) }
        out.mkdirs()
        val wanted = abis.get()
        logger.info("cargo-ndk for $wanted with ANDROID_NDK_HOME=${ndkDir.path}")
        execOperations.exec {
            workingDir = workspace.get().asFile
            executable = cargo.get()
            environment(extraEnvironment.get())
            environment("ANDROID_NDK_HOME", ndkDir.path)
            args(
                listOf("ndk") + wanted.flatMap { listOf("-t", it) } +
                    listOf("--platform", platform.get().toString(), "-o", out.path) + cargoArguments.get(),
            )
        }
        unexpectedOutput()?.let { throw GradleException(it) }
    }
}

fun CargoNdkBuild.configureCargoNdk(abiList: List<String>, features: List<String>) {
    dependsOn("checkRustTools")
    val native = rootProject.layout.projectDirectory.dir("native")
    workspace.set(native)
    nativeSources.from(fileTree(native) { exclude("target/**") })
    cargo.set(cargoExecutable())
    abis.set(abiList)
    // docs/agents/rust-native.md
    platform.set(24)
    cargoArguments.set(listOf("build", "--release", "-p", "fga-ffi") + features)
    ndkHome.set(providers.environmentVariable("ANDROID_NDK_HOME"))
    sdkDirectory.set(
        providers.environmentVariable("ANDROID_HOME")
            .orElse(androidComponents.sdkComponents.sdkDirectory.map { it.asFile.path }),
    )
}

// docs/design/0026-rust-score-reader-release.md
abstract class CheckRustTools : DefaultTask() {
    @get:Input
    abstract val cargo: Property<String>

    @get:Input
    @get:Optional
    abstract val ndkHome: Property<String>

    @get:Input
    abstract val sdkDirectory: Property<String>

    @get:Input
    abstract val pinnedNdk: Property<String>

    @get:Input
    abstract val allowOtherNdk: Property<Boolean>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun check() {
        val optOut = "This build type packages the Rust engine (design 0026). Install it, or build without the " +
            "engine with -Pfga.native=false (docs/agents/rust-native.md, \"Which builds carry the engine\")."
        val named = File(cargo.get())
        val cargoExe = if (named.isAbsolute) {
            named.takeIf { it.isFile }
        } else {
            System.getenv("PATH").orEmpty()
                .split(File.pathSeparatorChar)
                .filter { it.isNotEmpty() }
                .flatMap { dir -> listOf(File(dir, "cargo"), File(dir, "cargo.exe")) }
                .firstOrNull { it.isFile }
        }
        if (cargoExe == null) throw GradleException("cargo was not found (not in ~/.cargo/bin, not on PATH). $optOut")
        val (exit, output) = try {
            val process = ProcessBuilder(cargoExe.path, "ndk", "--version").redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().readText()
            process.waitFor() to text
        } catch (e: java.io.IOException) {
            throw GradleException("cargo-ndk could not be started through ${cargoExe.path}: ${e.message}. $optOut")
        }
        if (exit != 0) {
            throw GradleException(
                "cargo-ndk is not installed (`cargo ndk --version`: ${output.trim().take(300)}). $optOut",
            )
        }
        // docs/agents/rust-native.md
        val explicit = ndkHome.orNull
        val ndkDir = if (explicit != null) {
            File(explicit).also {
                if (!File(it, "source.properties").isFile) {
                    throw GradleException(
                        "ANDROID_NDK_HOME is $explicit, which holds no NDK (no source.properties). $optOut",
                    )
                }
            }
        } else {
            val ndkRoot = File(sdkDirectory.get(), "ndk")
            NdkLocator.newest(ndkRoot) ?: throw GradleException(
                "The Android NDK is missing: ANDROID_NDK_HOME is not set and ${ndkRoot.path} holds no NDK " +
                    "(install NDK ${pinnedNdk.get()}, the version native/ndk-version.txt names). $optOut",
            )
        }
        // docs/agents/rust-native.md
        val revision = NdkLocator.revision(ndkDir)
        if (revision != pinnedNdk.get() && !allowOtherNdk.get()) {
            throw GradleException(
                "The NDK at ${ndkDir.path} is $revision, but native/ndk-version.txt pins ${pinnedNdk.get()}. " +
                    "Set ANDROID_NDK_HOME to NDK ${pinnedNdk.get()}, or pass -Pfga.native.otherNdk=true to try " +
                    "this NDK on purpose (never for a release build).",
            )
        }
    }
}

// docs/agents/rust-native.md
object NdkLocator {
    fun newest(root: File): File? {
        fun version(dir: File) = dir.name.split('.').map { it.toIntOrNull() ?: -1 }
        val comparator = Comparator<File> { a, b ->
            val va = version(a)
            val vb = version(b)
            (0 until maxOf(va.size, vb.size)).map { (va.getOrNull(it) ?: -1).compareTo(vb.getOrNull(it) ?: -1) }
                .firstOrNull { it != 0 } ?: 0
        }
        return root.listFiles().orEmpty().filter { File(it, "source.properties").isFile }.maxWithOrNull(comparator)
    }

    fun revision(dir: File): String =
        Properties().apply { File(dir, "source.properties").inputStream().use { load(it) } }
            .getProperty("Pkg.Revision")?.trim()
            ?: throw GradleException("${dir.path}/source.properties has no Pkg.Revision")
}

if (engineRegistered) {
    val checkRustTools = tasks.register<CheckRustTools>("checkRustTools") {
        description = "Fails early when cargo, cargo-ndk or the NDK that the Rust engine needs is missing."
        cargo.set(cargoExecutable())
        ndkHome.set(providers.environmentVariable("ANDROID_NDK_HOME"))
        sdkDirectory.set(
            providers.environmentVariable("ANDROID_HOME")
                .orElse(androidComponents.sdkComponents.sdkDirectory.map { it.asFile.path }),
        )
        pinnedNdk.set(
            providers.fileContents(
                rootProject.layout.projectDirectory.file("native/ndk-version.txt"),
            ).asText.map { text ->
                text.lines().map { it.trim() }.single { it.isNotEmpty() && !it.startsWith("#") }
            },
        )
        allowOtherNdk.set(providers.gradleProperty("fga.native.otherNdk").map { it == "true" }.orElse(false))
    }

    val cargoNdkBuild = tasks.register<CargoNdkBuild>("cargoNdkBuild") {
        description = "Builds native/ with cargo-ndk for the shipped ABIs."
        configureCargoNdk(shippedAbis, cargoFeatures())
        outputDir.set(layout.buildDirectory.dir("generated/rustJniLibs"))
    }

    androidComponents {
        onVariants { variant ->
            if (carriesEngine(variant.buildType)) {
                // #535
                if (!nativeOrtEnabled) {
                    variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoNdkBuild, CargoNdkBuild::outputDir)
                }
                val preBuild = "pre${variant.name.replaceFirstChar { it.uppercase() }}Build"
                tasks.matching { it.name == preBuild }.configureEach { dependsOn(checkRustTools) }
            }
        }
    }

    // docs/agents/rust-native.md
    if (nativeCryptoEnabled) {
        val refuseCryptoProbes = tasks.register("refuseCryptoProbes") {
            description = "Fails: -Pfga.native.crypto=true is for the deviceTest build only."
            doLast {
                throw GradleException(
                    "-Pfga.native.crypto=true builds the crypto and TLS probes (ring, rustls, rcgen) into " +
                        "libfga_ffi.so; only the deviceTest build may carry them. Build " +
                        ":app:assembleDeviceTest with it, or leave it out (docs/agents/rust-native.md).",
                )
            }
        }
        androidComponents {
            onVariants { variant ->
                if (variant.buildType == "deviceTest") return@onVariants
                val preBuild = "pre${variant.name.replaceFirstChar { it.uppercase() }}Build"
                tasks.matching { it.name == preBuild }.configureEach { dependsOn(refuseCryptoProbes) }
            }
        }
    }
}

// #535, docs/agents/rust-native.md
abstract class ExtractOnnxRuntime : DefaultTask() {
    @get:InputFiles
    abstract val aar: ConfigurableFileCollection

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val archives: ArchiveOperations

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun extract() {
        // #535
        val digest = MessageDigest.getInstance("SHA-256")
        aar.singleFile.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != sha256.get()) {
            throw GradleException("${aar.singleFile.name} has SHA-256 $actual, expected ${sha256.get()}")
        }
        val wanted = abis.get()
        files.sync {
            from(archives.zipTree(aar.singleFile)) {
                include(wanted.map { "jni/$it/libonnxruntime.so" })
                eachFile { path = path.removePrefix("jni/") }
            }
            includeEmptyDirs = false
            into(outputDir)
        }
        val missing = wanted.filterNot { outputDir.get().file("$it/libonnxruntime.so").asFile.isFile }
        if (missing.isNotEmpty()) {
            throw GradleException("${aar.singleFile.name} has no libonnxruntime.so for $missing")
        }
    }
}

if (nativeOrtEnabled) {
    val onnxRuntimeAar = configurations.create("onnxRuntimeAar") {
        isTransitive = false
    }
    dependencies {
        onnxRuntimeAar("${libs.onnxruntime.android.get()}@aar")
    }
    val extractOnnxRuntime = tasks.register<ExtractOnnxRuntime>("extractOnnxRuntime") {
        description = "Extracts libonnxruntime.so from the onnxruntime-android AAR for fga-ffi."
        dependsOn("checkRustTools")
        aar.from(onnxRuntimeAar)
        abis.set(shippedAbis)
        // #541, docs/agents/rust-native.md
        sha256.set("72683787a80d0608a3121b967d8e1239aef48286826661c953211626690540a7")
        outputDir.set(layout.buildDirectory.dir("onnxruntime/jniLibs"))
    }

    // #535
    val ortBuilds = shippedAbis.map { abi ->
        val taskSuffix = abi.split('-', '_').joinToString("") { part -> part.replaceFirstChar { it.uppercase() } }
        tasks.register<CargoNdkBuild>("cargoNdkBuildOrt$taskSuffix") {
            description = "Builds native/ with the ort-probe feature for $abi."
            configureCargoNdk(listOf(abi), cargoFeatures("ort-probe"))
            outputDir.set(layout.buildDirectory.dir("generated/rustJniLibsOrt/$abi"))
            val runtimeDir = extractOnnxRuntime.flatMap { it.outputDir.dir(abi) }
            inputs.dir(runtimeDir).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("onnxRuntime")
            // #535
            extraEnvironment.put("ORT_PREFER_DYNAMIC_LINK", "1")
            extraEnvironment.put("ORT_LIB_PATH", runtimeDir.map { it.asFile.path })
        }
    }

    androidComponents {
        onVariants { variant ->
            variant.sources.jniLibs?.addGeneratedSourceDirectory(extractOnnxRuntime, ExtractOnnxRuntime::outputDir)
            ortBuilds.forEach { variant.sources.jniLibs?.addGeneratedSourceDirectory(it, CargoNdkBuild::outputDir) }
        }
    }
}

// #568, #795, docs/agents/rust-native.md
abstract class ProvideOcrModel : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val pinFile: RegularFileProperty

    @get:Input
    abstract val pinAssetName: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val noticeFile: RegularFileProperty

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val localModel: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @TaskAction
    fun provide() {
        val pin = Properties().apply { pinFile.get().asFile.inputStream().use { load(it) } }
        fun pinned(key: String) = pin.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw GradleException("${pinFile.get().asFile.name} has no $key")
        val name = pinned("file")
        if (!Regex("""[A-Za-z0-9._-]+\.onnx""").matches(name)) {
            throw GradleException(
                "model file name '$name' is not a plain .onnx name",
            )
        }
        val sha256 = pinned("sha256").lowercase()
        if (!Regex("[0-9a-f]{64}").matches(sha256)) throw GradleException("sha256 '$sha256' is not 64 hex digits")
        val size = pinned("size").toLongOrNull()?.takeIf { it > 0 }
            ?: throw GradleException("size '${pin.getProperty("size")}' is not a positive number")
        val url = pinned("url")

        val root = outputDir.get().asFile
        root.deleteRecursively()
        val dir = File(root, "ocr").apply { mkdirs() }
        val part = File(dir, "$name.part")
        try {
            val local = localModel.orNull?.asFile
            if (local != null) {
                logger.lifecycle("OCR model: checking $local")
                Files.copy(local.toPath(), part.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } else if (!fromCache(sha256, name, part, size)) {
                logger.lifecycle("OCR model: downloading $url")
                download(url, part, size)
                check(part, size, sha256)
                toCache(sha256, name, part)
            }
            check(part, size, sha256)
            Files.move(part.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            part.delete()
            throw e
        }
        Files.copy(pinFile.get().asFile.toPath(), File(dir, pinAssetName.get()).toPath())
        Files.copy(noticeFile.get().asFile.toPath(), File(dir, name.removeSuffix(".onnx") + ".NOTICE.txt").toPath())
    }

    // docs/agents/rust-native.md
    private fun cached(sha256: String, name: String): File? = cacheDir.orNull?.asFile?.let { File(it, "$sha256/$name") }

    private fun fromCache(sha256: String, name: String, target: File, size: Long): Boolean {
        val file = cached(sha256, name)?.takeIf { it.isFile } ?: return false
        Files.copy(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return try {
            check(target, size, sha256)
            logger.lifecycle("OCR model: from the local cache $file")
            true
        } catch (e: GradleException) {
            logger.warn("OCR model: the cached copy $file failed its check (${e.message}); downloading again")
            file.delete()
            target.delete()
            false
        }
    }

    private fun toCache(sha256: String, name: String, checked: File) {
        val file = cached(sha256, name) ?: return
        try {
            file.parentFile.mkdirs()
            val temp = File(file.parentFile, "$name.${ProcessHandle.current().pid()}.part")
            Files.copy(checked.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            Files.move(
                temp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: java.io.IOException) {
            logger.warn("OCR model: could not keep a copy in $file: ${e.message}")
        }
    }

    private fun httpsUri(text: String, what: String): URI {
        val uri = try {
            URI(text)
        } catch (e: java.net.URISyntaxException) {
            throw GradleException("$what '$text' is not a URL: ${e.message}")
        }
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty()) {
            throw GradleException("$what '$text' is not an https URL; the OCR model is only downloaded over HTTPS")
        }
        return uri
    }

    private fun download(url: String, target: File, size: Long) {
        var uri = httpsUri(url, "The pinned OCR model URL")
        var redirects = 0
        while (true) {
            val connection = uri.toURL().openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 30_000
                connection.readTimeout = 60_000
                connection.instanceFollowRedirects = false
                val status = connection.responseCode
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw GradleException(
                            "OCR model download from $uri answered HTTP $status without a Location",
                        )
                    if (++redirects > 5) {
                        throw GradleException(
                            "OCR model download from $url was redirected more than 5 times",
                        )
                    }
                    val next = try {
                        uri.resolve(URI(location))
                    } catch (e: java.net.URISyntaxException) {
                        throw GradleException(
                            "A redirect of the OCR model download to '$location' is not a URL: ${e.message}",
                        )
                    }
                    uri = httpsUri(next.toString(), "A redirect of the OCR model download to")
                    continue
                }
                if (status != 200) throw GradleException("OCR model download from $uri answered HTTP $status")
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 16)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > size) {
                                throw GradleException(
                                    "OCR model download from $url is longer than the pinned $size bytes",
                                )
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                return
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun check(file: File, size: Long, sha256: String) {
        val actualSize = file.length()
        if (actualSize != size) {
            throw GradleException(
                "OCR model has $actualSize bytes, the pin says $size (truncated or another file)",
            )
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != sha256) throw GradleException("OCR model has SHA-256 $actual, the pin says $sha256")
    }
}

val ocrModelPath: File? = providers.gradleProperty("fga.ocr.model").orNull?.let { rootProject.file(it) }
if (ocrModelPath != null && !engineRegistered) {
    throw GradleException("-Pfga.ocr.model has no use with -Pfga.native=false: no variant packages the model")
}
val koreanOcrModelPath: File? = providers.gradleProperty("fga.ocr.model.kr").orNull?.let { rootProject.file(it) }
if (koreanOcrModelPath != null && !engineRegistered) {
    throw GradleException("-Pfga.ocr.model.kr has no use with -Pfga.native=false: no variant packages the model")
}

// docs/design/0026-rust-score-reader-release.md, docs/agents/rust-native.md
abstract class CopyEngineNotices : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val noticesFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            from(noticesFile)
            into(outputDir.dir("ocr"))
        }
    }
}

// docs/agents/rust-native.md
abstract class CheckEngineApk : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val archives: ConfigurableFileCollection

    @get:Input
    abstract val entryPrefix: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val buildConfigSources: ConfigurableFileCollection

    @get:Input
    abstract val requiredEntries: ListProperty<String>

    @get:OutputFile
    abstract val stamp: RegularFileProperty

    @TaskAction
    fun check() {
        val found = archives.files.filter {
            it.isFile && (
                it.name.endsWith(".apk") ||
                    it.name.endsWith(".aab")
                )
        }.sortedBy { it.name }
        if (found.isEmpty()) {
            throw GradleException(
                "No APK or bundle in ${archives.files}; cannot check that it carries the Rust engine",
            )
        }
        val problems = mutableListOf<String>()
        for (archive in found) {
            val names = ZipFile(archive).use { zip -> zip.entries().asSequence().map { it.name }.toSet() }
            requiredEntries.get().map { entryPrefix.get() + it }.filterNot { it in names }.forEach {
                problems += "${archive.name} lacks $it"
            }
        }
        val buildConfig = buildConfigSources.asFileTree.matching { include("**/BuildConfig.java") }.files
        if (buildConfig.size != 1) {
            problems += "expected one generated BuildConfig.java, found ${buildConfig.size}"
        } else if (!Regex("""\bNATIVE_READER\s*=\s*true\s*;""").containsMatchIn(buildConfig.single().readText())) {
            problems += "BuildConfig.NATIVE_READER is not true in ${buildConfig.single()}"
        }
        if (problems.isNotEmpty()) {
            found.forEach { it.delete() }
            throw GradleException(
                "This variant carries the Rust engine (design 0026), but: " + problems.joinToString("; ") +
                    ". Deleted ${found.joinToString { it.path }}.",
            )
        }
        stamp.get().asFile.writeText("ok\n")
    }
}

// docs/agents/rust-native.md, docs/design/0026-rust-score-reader-release.md
abstract class CheckRustKeepRules : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mappingFile: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val seedsFile: RegularFileProperty

    @get:OutputFile
    abstract val stamp: RegularFileProperty

    @TaskAction
    fun check() {
        val seeds = seedsFile.get().asFile
        if (!seeds.isFile) {
            throw GradleException(
                "R8 wrote no ${seeds.path}; cannot check that RustSensing, RustCapture and RustCaptureEngine keep their native methods",
            )
        }
        val seedLines = seeds.readLines().map { it.trim() }.toSet()
        val sensing = "io.github.fate_grand_automata.sensing.RustSensing"
        val capture = "io.github.fate_grand_automata.capture.RustCapture"
        val engine = "io.github.fate_grand_automata.capture.RustCaptureEngine"
        val wanted = mapOf(
            sensing to listOf(
                "java.lang.String load(java.lang.String)",
                "int[] readScore(byte[],int,int)",
                "int[] readNpLevel(byte[],int,int)",
                "int[] readSkillLevel(byte[],int,int,int)",
                "int[] readNpTurns(byte[],int,int)",
                "int[] readBond(byte[],int,int,int)",
                "int[] readWeekly(byte[],int,int,int)",
                "int[] readGiftCount(byte[],int,int)",
                "int unload()",
                "int isLoaded()",
                "java.lang.String loadKorean(java.lang.String)",
                "int unloadKorean()",
            ),
            capture to listOf(
                "byte[] parse(java.lang.String,byte[],java.lang.String)",
            ),
            engine to listOf(
                "byte[] open(java.lang.String)",
                "byte[] parse(java.lang.String,byte[],java.lang.String)",
                "byte[] release(long)",
                "byte[] diagnose(long,java.lang.String,long)",
                "byte[] roster(long,java.lang.String,boolean,boolean,long)",
                "byte[] writeRoster(long)",
                "byte[] merge(long,java.lang.String,boolean,boolean,boolean,long,boolean)",
                "byte[] run(long,java.lang.String,long)",
                "byte[] outside(long,java.lang.String,java.lang.String[],long,java.lang.String)",
                "byte[] effect(int)",
                "byte[] stoppedAt(int)",
                "byte[] outsideLoad(java.lang.String[])",
                "byte[] restore(int,long,boolean)",
                "byte[] outsideSetRunning(boolean,long)",
                "byte[] outsideScriptStart(boolean,java.lang.String,java.lang.String[],long)",
                "byte[] outsideScriptEnd()",
                "byte[] outsideServiceStop(long)",
                "byte[] outsideDelete(java.lang.String)",
                "byte[] outsideClear()",
                "byte[] outsideDeleteEntry(java.lang.String)",
                "byte[] outsidePublish()",
                "byte[] outsideAccounts()",
                "byte[] runSetRunning(boolean,java.lang.String[],java.lang.String[],java.lang.String[])",
                "byte[] runStart(boolean,java.lang.String,java.lang.String[],java.lang.String[],java.lang.String[])",
                "byte[] runStopCollection(java.lang.String[],java.lang.String[],java.lang.String[])",
                "byte[] runFinish(java.lang.String[],java.lang.String[],java.lang.String[],boolean,int)",
                "byte[] runFinishPart(java.lang.String[],java.lang.String[],java.lang.String[],boolean,int,int)",
                "byte[] runDiscard()",
                "byte[] adoptFolder(java.lang.String,long)",
                "byte[] load()",
                "byte[] loadFolder(java.lang.String)",
                "byte[] writeDiagnostic(long)",
                "byte[] prefetch(java.lang.String)",
                "byte[] saveState(java.lang.String)",
                "byte[] retain(java.lang.String[])",
                "byte[] dropAccount(java.lang.String)",
                "byte[] clearAccounts()",
                "byte[] readState(java.lang.String,long,boolean)",
                "byte[] readEventState(java.lang.String,long,boolean,int)",
                "byte[] status()",
            ),
        )
        val missing =
            wanted.flatMap { (cls, natives) -> listOf(cls, "$cls: $cls INSTANCE") + natives.map { "$cls: $it" } }
                .filterNot { it in seedLines }
        val classLines = mappingFile.get().asFile.useLines { lines -> lines.filter { it.endsWith(":") }.toSet() }
        val renamed = wanted.keys.filterNot { "$it -> $it:" in classLines }
        if (missing.isNotEmpty() || renamed.isNotEmpty()) {
            throw GradleException(
                "R8 did not keep RustSensing, RustCapture and RustCaptureEngine for JNI " +
                    "(check app/proguard-rust.pro). " +
                    "Missing from ${seeds.path}: $missing" +
                    (
                        if (renamed.isNotEmpty()) {
                            "; ${mappingFile.get().asFile.path} does not map $renamed to themselves"
                        } else {
                            ""
                        }
                        ),
            )
        }
        stamp.get().asFile.writeText("ok\n")
    }
}

fun pinnedModelFile(pin: String): String = Properties().apply {
    rootProject.file(pin).inputStream().use { load(it) }
}.getProperty("file")?.trim() ?: throw GradleException("$pin has no file")
val ocrModelFileName: String = pinnedModelFile("native/ocr-model/model.properties")
val koreanOcrModelFileName: String = pinnedModelFile("native/ocr-model/korean-model.properties")
// docs/agents/rust-native.md
val engineApkEntries: List<String> = run {
    val listFile = layout.projectDirectory.file("engine-apk-entries.txt").asFile
    val abis = mutableListOf<String>()
    val templates = mutableListOf<String>()
    listFile.readLines().forEachIndexed { index, raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
        val kind = line.substringBefore(' ')
        val value = line.substringAfter(' ', "").trim()
        if (kind !in setOf("abi", "entry") || value.isEmpty() || ' ' in value) {
            throw GradleException("${listFile.path}:${index + 1} is not \"abi NAME\" or \"entry PATH\": $raw")
        }
        if (kind == "abi") abis += value else templates += value
    }
    if (abis != shippedAbis) {
        throw GradleException("The abi lines of ${listFile.path} ($abis) must equal shippedAbis ($shippedAbis)")
    }
    val stem = ocrModelFileName.removeSuffix(".onnx")
    val koreanStem = koreanOcrModelFileName.removeSuffix(".onnx")
    templates.flatMap { template ->
        (if ("{abi}" in template) abis.map { it as String? } else listOf(null)).map { abi ->
            val named = template.replace("{model_stem}", stem).replace("{model}", ocrModelFileName)
                .replace("{korean_model_stem}", koreanStem).replace("{korean_model}", koreanOcrModelFileName)
            val entry = if (abi != null) named.replace("{abi}", abi) else named
            if ('{' in entry || '}' in entry) {
                throw GradleException(
                    "Unknown placeholder in ${listFile.path}: $template",
                )
            }
            entry
        }
    }
}

if (engineRegistered) {
    val provideOcrModel = tasks.register<ProvideOcrModel>("provideOcrModel") {
        description = "Provides the pinned OCR model (checked by size and SHA-256) as an APK asset."
        dependsOn("checkRustTools")
        pinFile.set(rootProject.layout.projectDirectory.file("native/ocr-model/model.properties"))
        pinAssetName.set("ocr-model.properties")
        noticeFile.set(rootProject.layout.projectDirectory.file("native/ocr-model/NOTICE.txt"))
        if (ocrModelPath != null) localModel.set(ocrModelPath)
        cacheDir.set(File(gradle.gradleUserHomeDir, "caches/fga-ocr-model"))
        outputDir.set(layout.buildDirectory.dir("generated/ocrModelAssets"))
    }
    val provideKoreanOcrModel = tasks.register<ProvideOcrModel>("provideKoreanOcrModel") {
        description =
            "Provides the pinned Korean OCR model of the KR weekly route (checked by size and SHA-256) as an APK asset."
        dependsOn("checkRustTools")
        pinFile.set(rootProject.layout.projectDirectory.file("native/ocr-model/korean-model.properties"))
        pinAssetName.set("korean-ocr-model.properties")
        noticeFile.set(rootProject.layout.projectDirectory.file("native/ocr-model/korean-NOTICE.txt"))
        if (koreanOcrModelPath != null) localModel.set(koreanOcrModelPath)
        cacheDir.set(File(gradle.gradleUserHomeDir, "caches/fga-ocr-model"))
        outputDir.set(layout.buildDirectory.dir("generated/koreanOcrModelAssets"))
    }
    val copyEngineNotices = tasks.register<CopyEngineNotices>("copyEngineNotices") {
        description = "Copies native/THIRD_PARTY_NOTICES.txt into the assets of the variants that carry the engine."
        noticesFile.set(rootProject.layout.projectDirectory.file("native/THIRD_PARTY_NOTICES.txt"))
        outputDir.set(layout.buildDirectory.dir("generated/engineNoticeAssets"))
    }
    androidComponents {
        onVariants { variant ->
            if (!carriesEngine(variant.buildType)) return@onVariants
            val cap = variant.name.replaceFirstChar { it.uppercase() }
            variant.sources.assets?.addGeneratedSourceDirectory(provideOcrModel, ProvideOcrModel::outputDir)
            variant.sources.assets?.addGeneratedSourceDirectory(provideKoreanOcrModel, ProvideOcrModel::outputDir)
            variant.sources.assets?.addGeneratedSourceDirectory(copyEngineNotices, CopyEngineNotices::outputDir)
            // docs/agents/rust-native.md
            variant.proguardFiles.add(layout.projectDirectory.file("proguard-rust.pro"))

            val checkApk = tasks.register<CheckEngineApk>("checkEngineApk$cap") {
                description =
                    "Fails the ${variant.name} build when its APK lacks the Rust engine or NATIVE_READER is not true."
                archives.from(
                    variant.artifacts.get(SingleArtifact.APK).map { dir ->
                        dir.asFileTree.matching { include("*.apk") }
                    },
                )
                entryPrefix.set("")
                buildConfigSources.from(layout.buildDirectory.dir("generated/source/buildConfig/${variant.name}"))
                dependsOn("generate${cap}BuildConfig")
                requiredEntries.set(engineApkEntries)
                stamp.set(layout.buildDirectory.file("intermediates/checkEngineApk/${variant.name}/ok.txt"))
            }
            val checkBundle = tasks.register<CheckEngineApk>("checkEngineBundle$cap") {
                description =
                    "Fails the ${variant.name} bundle when it lacks the Rust engine or NATIVE_READER is not true."
                archives.from(variant.artifacts.get(SingleArtifact.BUNDLE))
                entryPrefix.set("base/")
                buildConfigSources.from(layout.buildDirectory.dir("generated/source/buildConfig/${variant.name}"))
                dependsOn("generate${cap}BuildConfig")
                requiredEntries.set(engineApkEntries)
                stamp.set(layout.buildDirectory.file("intermediates/checkEngineBundle/${variant.name}/ok.txt"))
            }
            // docs/agents/rust-native.md
            tasks.matching { it.name == "assemble$cap" || it.name == "install$cap" }.configureEach {
                dependsOn(checkApk)
            }
            tasks.matching { it.name == "bundle$cap" }.configureEach { dependsOn(checkBundle) }

            if (variant.isMinifyEnabled) {
                val mapping = variant.artifacts.get(SingleArtifact.OBFUSCATION_MAPPING_FILE)
                val checkKeep = tasks.register<CheckRustKeepRules>("checkRustKeepRules$cap") {
                    description =
                        "Fails the ${variant.name} build when R8 did not keep RustSensing, RustCapture, RustCaptureEngine and their natives."
                    mappingFile.set(mapping)
                    seedsFile.set(mapping.map { it.asFile.resolveSibling("seeds.txt") }.let { layout.file(it) })
                    stamp.set(layout.buildDirectory.file("intermediates/checkRustKeepRules/${variant.name}/ok.txt"))
                }
                // docs/agents/rust-native.md
                tasks.matching { it.name == "package$cap" || it.name == "package${cap}Bundle" }
                    .configureEach { dependsOn(checkKeep) }
            }
        }
    }
}

// docs/design/0026-rust-score-reader-release.md, owner 2026-11-21
val scoreScanBuildTypes = setOf("beta", "rust")
fun offersScoreScan(buildType: String?): Boolean = carriesEngine(buildType) && buildType in scoreScanBuildTypes
androidComponents {
    onVariants { variant ->
        val carries = carriesEngine(variant.buildType)
        val scoreScan = offersScoreScan(variant.buildType)
        variant.buildConfigFields?.put(
            "NATIVE_READER",
            com.android.build.api.variant.BuildConfigField(
                "boolean",
                carries.toString(),
                "the variant packages the Rust engine",
            ),
        )
        variant.buildConfigFields?.put(
            "SCORE_SCAN",
            com.android.build.api.variant.BuildConfigField(
                "boolean",
                scoreScan.toString(),
                "the owner's support score scan is offered",
            ),
        )
        if (scoreScan) {
            variant.sources.java?.addStaticSourceDirectory("src/scoreScan/java")
            variant.sources.res?.addStaticSourceDirectory("src/scoreScan/res")
        }
    }
}

// #568, docs/agents/rust-native.md
val rustBuildNumber: Int = providers.gradleProperty("fga.rust.build").orNull.let { raw ->
    when {
        raw == null -> 1
        Regex("[1-9][0-9]?").matches(raw) -> raw.toInt()
        else -> throw GradleException("-Pfga.rust.build must be a whole number from 1 to 99, got '$raw'")
    }
}
val rustNativeMissing = "The rust build type is the Rust test APK and always packages the Rust engine; " +
    "it cannot be built with -Pfga.native=false (see docs/agents/rust-native.md, \"Rust test APK\")."
val rustVariantTasks = listOf("assembleRust", "installRust", "bundleRust", "packageRust")
    .flatMap { listOf(it, ":app:$it") }
    .toSet()
if (!engineRegistered && gradle.startParameter.taskNames.any { it in rustVariantTasks }) {
    throw GradleException(rustNativeMissing)
}

if (!engineRegistered) {
    androidComponents {
        beforeVariants(selector().withBuildType("rust")) { it.enable = false }
    }
}

// docs/agents/releases-and-versioning.md
val versionProperties = Properties().apply {
    val file = rootProject.file("version.properties")
    if (!file.isFile) throw GradleException("version.properties is missing at ${file.path}")
    file.inputStream().use { load(it) }
}

fun versionProperty(key: String): String =
    versionProperties.getProperty(key)?.trim() ?: throw GradleException("version.properties has no $key")

val stableVersionName = versionProperty("stable.versionName").also {
    if (!Regex("""\d+\.\d+\.\d+""").matches(it)) throw GradleException("stable.versionName must be X.Y.Z, got $it")
}
val stableVersionCode = versionProperty("stable.versionCode").toInt()
val betaVersionName = versionProperty("beta.versionName").also {
    if (!Regex("""(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)-beta\.([1-9]\d*)""").matches(it)) {
        throw GradleException("beta.versionName must be X.Y.Z-beta.N with N >= 1, got $it")
    }
}
val betaVersionCode = versionProperty("beta.versionCode").toInt().also {
    if (it <= 0) throw GradleException("beta.versionCode must be positive, got $it")
}
val envVersionName: String? = System.getenv("FGA_VERSION_NAME")
val envVersionCode: Int? = System.getenv("FGA_VERSION_CODE")?.toInt()

androidComponents {
    onVariants { variant ->
        val beta = variant.buildType == "beta" || variant.buildType == "deviceTest"
        // #568
        val rust = variant.buildType == "rust"
        val name = if (rust) {
            "$betaVersionName-rust.$rustBuildNumber"
        } else {
            envVersionName
                ?: if (beta) betaVersionName else stableVersionName
        }
        val code = if (rust) betaVersionCode else envVersionCode ?: if (beta) betaVersionCode else stableVersionCode
        variant.outputs.forEach { output ->
            output.versionName.set(name)
            output.versionCode.set(code)
        }
    }
}

// #128, docs/agents/releases-and-versioning.md
abstract class SignRotatedApk : DefaultTask() {
    @get:Internal
    abstract val apk: RegularFileProperty

    @get:Input
    abstract val debugOnly: Property<Boolean>

    @get:Internal
    abstract val debugKeystore: RegularFileProperty

    @get:Internal
    abstract val lineage: RegularFileProperty

    @get:Input
    @get:Optional
    abstract val propertiesPathOverride: Property<String>

    @get:Input
    abstract val userHome: Property<String>

    @get:Input
    abstract val buildToolsVersion: Property<String>

    @get:Internal
    abstract val sdkDirectory: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun sign() {
        val apkFile = apk.get().asFile
        if (debugOnly.get()) {
            logger.lifecycle(
                "NOTE: ${apkFile.name} is signed with the public debug key only (CI or -PfgaDebugSigning=true). " +
                    "For testing; it cannot update a release-signed install.",
            )
            return
        }
        if (!apkFile.isFile) throw GradleException("APK to sign is missing: ${apkFile.path}")
        try {
            signRotated(apkFile)
        } catch (e: Exception) {
            apkFile.delete()
            throw e
        }
    }

    private fun entryNames(file: File): Set<String> = ZipFile(file).use { zip ->
        zip.entries().asSequence().map { it.name }.filterNot { name ->
            name == "META-INF/MANIFEST.MF" ||
                (name.startsWith("META-INF/") && listOf(".SF", ".RSA", ".DSA", ".EC").any { name.endsWith(it) })
        }.toSet()
    }

    private fun signRotated(apkFile: File) {
        val guide = "docs/agents/releases-and-versioning.md (Release signing)"

        val propsFile = File(
            propertiesPathOverride.orNull ?: "${userHome.get()}/.fga-signing/signing.properties",
        )
        if (!propsFile.isFile) {
            throw GradleException(
                "Release signing properties file not found: ${propsFile.path}. " +
                    "Create it or set FGA_SIGNING_PROPERTIES, or pass -PfgaDebugSigning=true for a test build. See $guide.",
            )
        }
        val props = Properties().apply { propsFile.inputStream().use { load(it) } }
        fun prop(key: String) = props.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw GradleException("Key '$key' is missing in ${propsFile.path}. See $guide.")
        val storeFile = File(prop("storeFile"))
        if (!storeFile.isFile) {
            throw GradleException(
                "Release keystore not found: ${storeFile.path} (storeFile in ${propsFile.path}). See $guide.",
            )
        }
        val lineageFile = lineage.get().asFile
        if (!lineageFile.isFile) {
            throw GradleException(
                "Key rotation lineage not found: ${lineageFile.path}. See app/signing/README.md and $guide.",
            )
        }
        val debugStore = debugKeystore.get().asFile
        val jar = File(sdkDirectory.get().asFile, "build-tools/${buildToolsVersion.get()}/lib/apksigner.jar")
        if (!jar.isFile) {
            throw GradleException(
                "apksigner.jar not found: ${jar.path}. Install Android build-tools ${buildToolsVersion.get()}.",
            )
        }

        val signed = File(apkFile.parentFile, apkFile.name + ".rotated")
        val javaExe = File(System.getProperty("java.home"), "bin/java").path
        val command = listOf(
            javaExe, "-jar", jar.path, "sign",
            "--lineage", lineageFile.path,
            "--rotation-min-sdk-version", "28",
            "--v2-signing-enabled", "true",
            "--v3-signing-enabled", "true",
            "--in", apkFile.path,
            "--out", signed.path,
            "--ks", debugStore.path, "--ks-key-alias", "fgadebug",
            "--ks-pass", "env:FGA_OLD_STORE_PASS", "--key-pass", "env:FGA_OLD_KEY_PASS",
            "--next-signer",
            "--ks", storeFile.path, "--ks-key-alias", prop("keyAlias"),
            "--ks-pass", "env:FGA_NEW_STORE_PASS", "--key-pass", "env:FGA_NEW_KEY_PASS",
        )
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        builder.environment().apply {
            put("FGA_OLD_STORE_PASS", "123abc")
            put("FGA_OLD_KEY_PASS", "123abc")
            put("FGA_NEW_STORE_PASS", prop("storePassword"))
            put("FGA_NEW_KEY_PASS", prop("keyPassword"))
        }
        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()
        if (process.waitFor() != 0) {
            signed.delete()
            throw GradleException("apksigner failed for ${apkFile.name}:\n$output")
        }
        // docs/agents/rust-native.md
        val before = entryNames(apkFile)
        val after = entryNames(signed)
        if (before != after) {
            signed.delete()
            throw GradleException(
                "apksigner changed the entries of ${apkFile.name}: added ${(after - before).sorted()}, removed ${(before - after).sorted()}",
            )
        }
        Files.move(signed.toPath(), apkFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        logger.lifecycle("Signed ${apkFile.name} with the rotated release key (lineage ${lineageFile.name}).")
    }
}

val debugSigningOnly: Provider<Boolean> = providers.environmentVariable("CI").map { it == "true" }
    .orElse(false)
    .zip(providers.gradleProperty("fgaDebugSigning").map { it == "true" }.orElse(false)) { a, b -> a || b }

(listOf("ci", "beta") + if (engineRegistered) listOf("rust") else emptyList()).forEach { buildType ->
    val signTask = tasks.register<SignRotatedApk>("sign${buildType.replaceFirstChar { it.uppercase() }}Rotated") {
        description = "Re-signs the $buildType APK with the rotated release key (or logs debug-only signing)."
        apk.set(layout.buildDirectory.file("outputs/apk/$buildType/app-$buildType.apk"))
        debugOnly.set(debugSigningOnly)
        debugKeystore.set(layout.projectDirectory.file("fgadebug.keystore"))
        lineage.set(layout.projectDirectory.file("signing/fga-lineage.bin"))
        propertiesPathOverride.set(providers.environmentVariable("FGA_SIGNING_PROPERTIES"))
        userHome.set(providers.systemProperty("user.home"))
        buildToolsVersion.set(provider { android.buildToolsVersion })
        sdkDirectory.set(androidComponents.sdkComponents.sdkDirectory)
    }
    tasks.matching { it.name == "assemble${buildType.replaceFirstChar { c -> c.uppercase() }}" }
        .configureEach { finalizedBy(signTask) }
}

android {
    sourceSets {
        getByName("test").kotlin.directories.add("src/captureTest/kotlin")
        getByName("androidTest").kotlin.directories.add("src/captureTest/kotlin")
    }

    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    androidResources {
        generateLocaleConfig = true
    }

    defaultConfig {
        applicationId = "io.github.fate_grand_automata"
        minSdk = 24
        targetSdk = 36
        versionCode = envVersionCode ?: stableVersionCode
        versionName = envVersionName ?: stableVersionName
        testInstrumentationRunner = "io.github.fate_grand_automata.qa.SupportDeviceTestRunner"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("fgadebug.keystore")
            storePassword = "123abc"
            keyAlias = "fgadebug"
            keyPassword = "123abc"
        }
        create("release") {
            storeFile = file("fgautomata.keystore")
            storePassword = System.getenv("KEYSTORE_PASS")
            keyAlias = "fgautomata"
            keyPassword = System.getenv("KEYSTORE_PASS")
        }
    }

    buildTypes {
        getByName("debug") {
            isDebuggable = true
            applicationIdSuffix = ".test"
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = true
            // TODO test app extensively before enabling
            // isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        create("ci") {
            initWith(getByName("release"))
            applicationIdSuffix = ".cardcount"
            signingConfig = signingConfigs.getByName("debug")

            ndk {
                //noinspection ChromeOsAbiSupport
                abiFilters.addAll(shippedAbis)
            }
        }
        create("beta") {
            initWith(getByName("ci"))
            applicationIdSuffix = ".beta"
            matchingFallbacks += listOf("ci", "release")
        }
        // #568
        create("rust") {
            initWith(getByName("beta"))
            applicationIdSuffix = ".rust"
            matchingFallbacks += listOf("beta", "ci", "release")
        }
        create("deviceTest") {
            initWith(getByName("beta"))
            applicationIdSuffix = ".qa"
            isMinifyEnabled = false
            matchingFallbacks += listOf("beta", "ci", "release")
        }
    }
    lint {
        abortOnError = true
        baseline = file("lint-baseline.xml")
        error += "StringFormatCount"
        disable += "MissingTranslation"
        // docs/agents/dependencies.md
        disable +=
            listOf("NewerVersionAvailable", "GradleDependency", "AndroidGradlePluginVersion", "SimilarGradleDependency")
    }
    // run tests in CI builds instad of debug
    testBuildType = if (providers.gradleProperty("fgaDeviceTests").orNull == "true") "deviceTest" else "ci"

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    namespace = "io.github.fate_grand_automata"
}

kotlin {
    compilerOptions {
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        optIn.add("androidx.compose.foundation.ExperimentalFoundationApi")
        optIn.add("androidx.compose.animation.ExperimentalAnimationApi")
        optIn.add("androidx.compose.ui.ExperimentalComposeUiApi")
        optIn.add("androidx.compose.foundation.layout.ExperimentalLayoutApi")
        optIn.add("androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi")
    }
}

dependencies {
    implementation(project(":libautomata"))
    implementation(project(":scripts"))
    implementation(project(":prefs"))

    implementation(libs.kotlin.stdlib)

    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)

    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.constraintlayout)

    implementation(libs.opencv)

    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.viewmodel.savedstate)
    implementation(libs.lifecycle.viewmodel.compose)

    implementation(libs.kotlinx.serialization.json)

    implementation(libs.dagger.hilt.android)
    ksp(libs.dagger.hilt.compiler)

    implementation(libs.timber)

    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    androidTestImplementation(testFixtures(project(":scripts")))
    testImplementation(testFixtures(project(":scripts")))
    androidTestImplementation(composeBom)
    androidTestImplementation(libs.junit4)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.window.size)
    implementation(libs.compose.material.icons.core)
    implementation(libs.compose.material.icons.extended)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)

    implementation(libs.accompanist.permissions)

    implementation(libs.coil)
    implementation(libs.coil.gif)
    implementation(libs.coil.network)

    implementation(libs.reorderable)

    implementation(libs.androidx.core.remoteviews)
    implementation(libs.androidx.work.runtime)

    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // #362
    implementation(libs.libsu.core)
    implementation(libs.libsu.service)

    testImplementation(platform(libs.junit.bom)) {
        because("kotlin-test comes with conflicting junit versions")
    }
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.willowtreeapps.assertk)

    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(composeBom)
    testImplementation(libs.compose.ui.test.junit4)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    maxHeapSize = "1g"

    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED", "-XX:+ExitOnOutOfMemoryError")

    val supportAssets = layout.projectDirectory.dir("src/main/assets/Support")

    /*
     * Assets are not on the unit test classpath, and relying on the working directory breaks
     * as soon as the test is run from the IDE instead of Gradle.
     */
    systemProperty("fga.supportAssets", supportAssets.asFile.path)

    val ocrModelPin = rootProject.layout.projectDirectory.file("native/ocr-model/model.properties")
    systemProperty("fga.ocrModelPin", ocrModelPin.asFile.path)
    inputs.file(ocrModelPin).withPathSensitivity(PathSensitivity.NONE).withPropertyName("ocrModelPin")
    val koreanOcrModelPin = rootProject.layout.projectDirectory.file("native/ocr-model/korean-model.properties")
    systemProperty("fga.koreanOcrModelPin", koreanOcrModelPin.asFile.path)
    inputs.file(koreanOcrModelPin).withPathSensitivity(PathSensitivity.NONE).withPropertyName("koreanOcrModelPin")
    val scoreWireCodes = rootProject.layout.projectDirectory.file("native/fga-ffi/src/score_engine/wire-codes.txt")
    systemProperty("fga.scoreWireCodes", scoreWireCodes.asFile.path)
    inputs.file(scoreWireCodes).withPathSensitivity(PathSensitivity.NONE).withPropertyName("scoreWireCodes")

    dependsOn(copyLicenseAsset)
    systemProperty(
        "fga.licenseAsset",
        layout.buildDirectory.file("generated/licenseAssets/LICENSE").get().asFile.path,
    )
    inputs.file(
        layout.buildDirectory.file("generated/licenseAssets/LICENSE"),
    ).withPathSensitivity(PathSensitivity.NONE).withPropertyName("licenseAsset")
    val rootLicense = rootProject.layout.projectDirectory.file("LICENSE")
    systemProperty("fga.rootLicense", rootLicense.asFile.path)
    inputs.file(rootLicense).withPathSensitivity(PathSensitivity.NONE).withPropertyName("rootLicense")

    // docs/design/0027-capture-rust.md
    val captureC2OldFiles = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/old-files")
    systemProperty("fga.captureC2OldFiles", captureC2OldFiles.asFile.path)
    inputs.dir(captureC2OldFiles).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2OldFiles")
    val captureC2Merge = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/merge")
    systemProperty("fga.captureC2Merge", captureC2Merge.asFile.path)
    inputs.dir(captureC2Merge).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2Merge")
    val captureC2Friends = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/friends")
    systemProperty("fga.captureC2Friends", captureC2Friends.asFile.path)
    inputs.dir(captureC2Friends).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2Friends")
    val captureC2Steps = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/steps")
    systemProperty("fga.captureC2Steps", captureC2Steps.asFile.path)
    inputs.dir(captureC2Steps).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2Steps")
    val captureC2Battles = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/battles")
    systemProperty("fga.captureC2Battles", captureC2Battles.asFile.path)
    inputs.dir(captureC2Battles).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2Battles")
    val captureC2Outside = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/outside")
    systemProperty("fga.captureC2Outside", captureC2Outside.asFile.path)
    inputs.dir(captureC2Outside).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2Outside")
    val captureC2Engine = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/engine")
    systemProperty("fga.captureC2Engine", captureC2Engine.asFile.path)
    inputs.dir(captureC2Engine).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2Engine")

    // #687
    val appManifest = layout.projectDirectory.file("src/main/AndroidManifest.xml")
    systemProperty("fga.appManifest", appManifest.asFile.path)
    inputs.file(appManifest).withPathSensitivity(PathSensitivity.NONE).withPropertyName("appManifest")
    val proguardRules = layout.projectDirectory.file("proguard-rules.pro")
    systemProperty("fga.proguardRules", proguardRules.asFile.path)
    inputs.file(proguardRules).withPathSensitivity(PathSensitivity.NONE).withPropertyName("proguardRules")
    val servantNamesKo = layout.projectDirectory.file("src/main/assets/servant-names-ko.json")
    systemProperty("fga.servantNamesKo", servantNamesKo.asFile.path)
    inputs.file(servantNamesKo).withPathSensitivity(PathSensitivity.NONE).withPropertyName("servantNamesKo")

    /*
     * Triggers the task when the support assets change, so that the system property above is always
     * up to date.
     */
    inputs.dir(supportAssets).withPathSensitivity(PathSensitivity.RELATIVE)
}

val screenshotRunRequested = gradle.startParameter.taskNames.any { it.contains("Roborazzi", ignoreCase = true) }
if (!screenshotRunRequested) {
    tasks.withType<Test>().configureEach {
        filter.excludeTestsMatching("*ScreenshotTest")
    }
}
