package snd.komelia

import dev.dirs.ProjectDirectories
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.notExists

object AppDirectories {
    private val mangaJaNaiModelFiles = listOf(
        "2x_MangaJaNai_1200p_V1_ESRGAN_70k.onnx",
        "2x_MangaJaNai_1300p_V1_ESRGAN_75k.onnx",
        "2x_MangaJaNai_1400p_V1_ESRGAN_70k.onnx",
        "2x_MangaJaNai_1500p_V1_ESRGAN_90k.onnx",
        "2x_MangaJaNai_1600p_V1_ESRGAN_90k.onnx",
        "2x_MangaJaNai_1920p_V1_ESRGAN_70k.onnx",
        "2x_MangaJaNai_2048p_V1_ESRGAN_95k.onnx",
    )

    private val mangaJaNaiIllustrationModelFiles = listOf(
        "2x_IllustrationJaNai_V1_ESRGAN_120k.onnx",
        "4x_IllustrationJaNai_V1_ESRGAN_135k.onnx",
    )

    /**
     * Komelia's data directory: %APPDATA%\Komelia\data on Windows.
     *
     * On Windows dev.dirs resolves known folders by starting powershell.exe and compiling a C# snippet, which takes
     * one to two seconds on slower machines and was paid before the first window could show.
     * %APPDATA% is the same known folder (FOLDERID_RoamingAppData, folder redirection included),
     * so the path does not change.
     */
    val dataDir: Path = windowsDataDir()
        ?: Path(ProjectDirectories.from("io.github.snd-r.komelia", "", "Komelia").dataDir)

    val onnxRuntimeInstallPath: Path = dataDir.resolve("onnxruntime")
    val onnxRuntimeWorkingDir: Path = onnxRuntimeInstallPath.resolve("data")
    private val onnxModelsPath = dataDir.resolve("onnx")

    val mangaJaNaiOldInstallPath: Path = dataDir.resolve("mangajanai")
    val mangaJaNaiInstallPath: Path = onnxModelsPath.resolve("mangajanai")
    val panelDetectionInstallPath: Path = onnxModelsPath.resolve("panels")
    val panelDetectionModelPath: Path = panelDetectionInstallPath.resolve("rf-detr-med.onnx")
    val fontDirectory: Path = dataDir.resolve("fonts")

    val defaultOfflineLibraryPath: Path = dataDir.resolve("offline_libraries")

    fun containsMangaJaNaiModels(): Boolean {
        if (mangaJaNaiInstallPath.notExists()) return false
        val entries = mangaJaNaiInstallPath.listDirectoryEntries().map { it.fileName.toString() }
        return entries.containsAll(mangaJaNaiModelFiles) &&
                entries.any { mangaJaNaiIllustrationModelFiles.contains(it) }
    }

    private val cachePath: Path = Path(System.getProperty("java.io.tmpdir")).resolve("komelia")
    val okHttpCachePath: Path = cachePath.resolve("okHttp")
    val coilCachePath: Path = cachePath.resolve("coil")
    val readerCachePath: Path = cachePath.resolve("reader")
    val readerUpscaleCachePath: Path = cachePath.resolve("reader_upscale")

    val databaseDirectory: Path = dataDir

    private fun windowsDataDir(): Path? {
        if (System.getProperty("os.name")?.startsWith("Windows") != true) return null
        val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() } ?: return null
        return Path(appData).resolve("Komelia").resolve("data")
    }
}
