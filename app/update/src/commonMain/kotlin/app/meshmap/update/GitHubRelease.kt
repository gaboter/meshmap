package app.meshmap.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class GitHubRelease(@SerialName("tag_name") val tag: String, val assets: List<Asset> = emptyList()) {

    @Serializable
    data class Asset(
        val name: String,
        val size: Long,
        @SerialName("browser_download_url") val url: String,
        val digest: String? = null,
    )
}

private val json = Json { ignoreUnknownKeys = true }
private val VERSION = Regex("""\d+(\.\d+)*""")
private val SHA256 = Regex("[0-9a-f]{64}")
private const val HTTPS = "https://"

/**
 * Что ответ GitHub значит для версии [installed]. Выпуск без файла с расширением [kind] нас не касается.
 *
 * @throws IllegalArgumentException если ответ не разобрать или файл предлагают скачать без шифрования.
 */
internal fun readRelease(text: String, installed: String, kind: String): Checked {
    val latest = json.decodeFromString<GitHubRelease>(text)
    val version = latest.tag.removePrefix("v")
    if (!isNewer(version, than = installed)) return Checked.Latest
    val asset = latest.assets.find { it.name == fileName(version, kind) } ?: return Checked.Latest
    require(asset.url.startsWith(HTTPS) && asset.size > 0) { "Файл выпуска не подходит" }
    val digest = asset.digest?.lowercase()?.removePrefix("sha256:")?.takeIf(SHA256::matches)
    return Checked.Found(Release(version, asset.url, asset.size, digest))
}

internal fun fileName(version: String, kind: String): String = "meshmap-$version.$kind"

/** Сравнивает числами: 0.10.0 новее, чем 0.9.0. */
internal fun isNewer(version: String, than: String): Boolean {
    val (left, right) = numbers(version) to numbers(than)
    return (0 until maxOf(left.size, right.size))
        .map { left.getOrElse(it) { 0 } compareTo right.getOrElse(it) { 0 } }
        .firstOrNull { it != 0 }?.let { it > 0 } ?: false
}

private fun numbers(version: String): List<Int> {
    require(VERSION.matches(version)) { "Непонятная версия $version" }
    return version.split('.').map(String::toInt)
}
