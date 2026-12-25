import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.library(name: String) = findLibrary(name).get()

internal fun VersionCatalog.int(name: String) = findVersion(name).get().requiredVersion.toInt()

/** `:feature:game` -> `app.meshmap.feature.game` */
internal val Project.moduleNamespace: String
    get() = "app.meshmap" + path.replace(':', '.')
