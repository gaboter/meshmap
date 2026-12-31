import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** Кладёт стиль карты из `map/dist` в приложение и меняет в нём то, что в телефоне работает иначе. */
abstract class PrepareMapStyle : DefaultTask() {

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    /** Буквы для подписей. На Android они и так лежат в assets. */
    @get:Optional
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val glyphs: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun prepare() {
        val target = output.get().dir("map").asFile
        target.deleteRecursively()
        // Рядом с темами лежит то, что нужно только для их сборки.
        source.get().asFile.listFiles().orEmpty().filter { it.isDirectory }.forEach { folder ->
            val theme = target.resolve(folder.name)
            folder.copyRecursively(theme)
            val file = theme.resolve("style.json")
            @Suppress("UNCHECKED_CAST")
            val style = JsonSlurper().parse(file) as MutableMap<String, Any?>
            style["sprite"] = "asset://map/${theme.name}/sprite"
            useServerContours(style)
            useOwnFont(style)
            file.writeText(JsonOutput.toJson(style))
        }
        if (glyphs.isPresent) glyphs.get().asFile.copyRecursively(target.resolve("glyphs"))
    }

    /** В макете горизонтали считает браузер, а телефон берёт готовые с сервера. */
    @Suppress("UNCHECKED_CAST")
    private fun useServerContours(style: MutableMap<String, Any?>) {
        val contours = (style["sources"] as Map<String, MutableMap<String, Any?>>).getValue("contours")
        contours["tiles"] = listOf("https://tiles.versatiles.org/tiles/contour-vector/{z}/{x}/{y}")
        contours["minzoom"] = 4
        contours["maxzoom"] = 13
    }

    /** Буквы для подписей лежат в приложении: без интернета взять их негде. */
    @Suppress("UNCHECKED_CAST")
    private fun useOwnFont(style: MutableMap<String, Any?>) {
        style["glyphs"] = "asset://map/glyphs/{fontstack}/{range}.pbf"
        (style["layers"] as List<Map<String, Any?>>).mapNotNull { it["layout"] as? MutableMap<String, Any?> }
            .filter { "text-font" in it }
            .forEach { it["text-font"] = listOf("fira_sans_condensed_regular") }
    }
}
