import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import javax.inject.Inject

/** Собирает ядро на Rust под процессоры телефонов и складывает библиотеки по папкам ABI. */
abstract class CargoBuild @Inject constructor(private val exec: ExecOperations) : DefaultTask() {

    /** ABI Android -> цель Rust. */
    @get:Input
    abstract val targets: MapProperty<String, String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val workspace: DirectoryProperty

    @get:Internal
    abstract val ndk: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun build() {
        val host = if (System.getProperty("os.name").startsWith("Windows")) "windows-x86_64" else "linux-x86_64"
        val tools = ndk.get().dir("toolchains/llvm/prebuilt/$host/bin").asFile
        val script = if (host.startsWith("windows")) ".cmd" else ""
        val exe = if (host.startsWith("windows")) ".exe" else ""

        val rustFlags = listOf(
            // Android 15 работает и на страницах памяти по 16 КБ.
            "-Clink-arg=-Wl,-z,max-page-size=16384",
            // Иначе в библиотеку попадает имя пользователя из путей к исходникам.
            "--remap-path-prefix=${System.getProperty("user.home")}=~",
            "--remap-path-prefix=${workspace.get().asFile.path}=core",
        )

        targets.get().forEach { (abi, target) ->
            val clang = File(tools, clangPrefix(target) + minSdk.get() + "-clang" + script).path
            val archiver = File(tools, "llvm-ar$exe").path
            exec.exec {
                workingDir = workspace.get().asFile
                environment("CARGO_TARGET_${target.uppercase().replace('-', '_')}_LINKER", clang)
                environment("CC_$target", clang)
                environment("AR_$target", archiver)
                environment("CARGO_ENCODED_RUSTFLAGS", rustFlags.joinToString("\u001f"))
                commandLine("cargo", "build", "--release", "-p", "meshmap-ffi", "--target", target)
            }
            val library = workspace.get().file("target/$target/release/libmeshmap.so").asFile
            library.copyTo(output.get().file("$abi/libmeshmap.so").asFile, overwrite = true)
        }
    }

    private fun clangPrefix(target: String) =
        if (target == "armv7-linux-androideabi") "armv7a-linux-androideabi" else target
}
