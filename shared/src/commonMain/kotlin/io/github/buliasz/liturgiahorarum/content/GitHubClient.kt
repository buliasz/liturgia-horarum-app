// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import io.github.buliasz.liturgiahorarum.shared.ContentSource
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.utils.io.readAvailable
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

/** What a text repository currently offers. */
sealed class RemoteCheck {
    /** Nothing changed since the check that returned [etag]. */
    data object NotModified : RemoteCheck()

    /** [version]: release tag or commit; [downloadUrl]: release asset (API URL) or source archive. */
    data class Available(val version: String, val downloadUrl: String, val etag: String?) : RemoteCheck()
}

/**
 * Reads text packages from GitHub: the `.zip` asset of the latest release (preferably `package.zip`) or, for a
 * repository without releases, the archive of its default branch. A token, when given, is sent only to
 * api.github.com (downloads redirect to other hosts that must not receive it).
 */
class GitHubClient(private val http: HttpClient, private val apiBase: String = "https://api.github.com") {

    private val apiHost = Url(apiBase).host

    /** @throws PackageException */
    suspend fun check(source: ContentSource.GitHubRepository, token: String?, etag: String?): RemoteCheck {
        val releaseUrl = "$apiBase/repos/${source.slug}/releases/latest"
        val release = request(releaseUrl, token, etag = etag) { response ->
            when (response.status.value) {
                304 -> RemoteCheck.NotModified
                404 -> null
                in 200..299 -> {
                    val json = parse(response.bodyAsText())
                    val tag = json.string("tag_name") ?: throw PackageException(PackageErrorKind.NOT_FOUND)
                    val assets = (json.node("assets") as? YamlList)?.items.orEmpty().mapNotNull { it as? YamlMap }
                        .filter { it.string("name")?.endsWith(".zip", ignoreCase = true) == true }
                    val asset = assets.firstOrNull { it.string("name") == "package.zip" } ?: assets.firstOrNull()
                    if (asset == null) null
                    else RemoteCheck.Available(tag, asset.string("url")!!, response.headers[HttpHeaders.ETag])
                }
                else -> throw failure(response)
            }
        }
        if (release != null) return release

        // No release with a package: use the sources of the default branch.
        val commitsUrl = "$apiBase/repos/${source.slug}/commits?per_page=1"
        return request(commitsUrl, token, etag = etag) { response ->
            when (response.status.value) {
                304 -> RemoteCheck.NotModified
                in 200..299 -> {
                    val sha = ((parse(response.bodyAsText()) as? YamlList)?.items?.firstOrNull() as? YamlMap)?.string("sha")
                        ?: throw PackageException(PackageErrorKind.NOT_FOUND)
                    RemoteCheck.Available(sha.take(7), "$apiBase/repos/${source.slug}/zipball", response.headers[HttpHeaders.ETag])
                }
                else -> throw failure(response)
            }
        }
    }

    /** Downloads [available] into [target]. @throws PackageException */
    suspend fun download(available: RemoteCheck.Available, token: String?, target: Path, fileSystem: FileSystem = FileSystem.SYSTEM) {
        request(available.downloadUrl, token, accept = "application/octet-stream") { response ->
            if (response.status.value !in 200..299) throw failure(response)
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(64 * 1024)
            fileSystem.sink(target).buffer().use { sink ->
                while (true) {
                    val n = channel.readAvailable(buffer, 0, buffer.size)
                    if (n == -1) break
                    if (n > 0) sink.write(buffer, 0, n)
                }
            }
        }
    }

    /** GET following redirects manually, so that the token never leaves api.github.com. */
    private suspend fun <T> request(
        url: String,
        token: String?,
        etag: String? = null,
        accept: String = "application/vnd.github+json",
        block: suspend (HttpResponse) -> T,
    ): T {
        var current = url
        repeat(6) {
            val sameHost = Url(current).host == apiHost
            val builder: HttpRequestBuilder.() -> Unit = {
                header(HttpHeaders.Accept, accept)
                header(HttpHeaders.UserAgent, "LiturgiaHorarum-App")
                if (sameHost) {
                    header("X-GitHub-Api-Version", "2022-11-28")
                    if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
                    if (etag != null) header(HttpHeaders.IfNoneMatch, etag)
                }
            }
            val result: Any? = try {
                http.prepareGet(current, builder).execute { response ->
                    if (response.status.value in setOf(301, 302, 303, 307, 308)) {
                        Redirect(response.headers[HttpHeaders.Location] ?: throw PackageException(PackageErrorKind.NETWORK, "redirect"))
                    } else {
                        Done(block(response))
                    }
                }
            } catch (e: PackageException) {
                throw e
            } catch (e: Exception) {
                throw PackageException(PackageErrorKind.NETWORK, e.message, e)
            }
            when (result) {
                is Redirect -> current = Url(current).resolve(result.location)
                is Done<*> -> @Suppress("UNCHECKED_CAST") return result.value as T
            }
        }
        throw PackageException(PackageErrorKind.NETWORK, "too many redirects")
    }

    private class Redirect(val location: String)
    private class Done<T>(val value: T)

    private fun Url.resolve(location: String): String = when {
        location.startsWith("http://") || location.startsWith("https://") -> location
        location.startsWith("/") -> "${protocol.name}://$hostWithPortIfSpecified$location"
        else -> location
    }

    private val Url.hostWithPortIfSpecified: String
        get() = if (specifiedPort == 0 || specifiedPort == protocol.defaultPort) host else "$host:$specifiedPort"

    private fun failure(response: HttpResponse): PackageException {
        val remaining = response.headers["X-RateLimit-Remaining"]
        return when (response.status.value) {
            401 -> PackageException(PackageErrorKind.ACCESS_DENIED)
            403, 429 -> if (remaining == "0" || response.headers[HttpHeaders.RetryAfter] != null)
                PackageException(PackageErrorKind.RATE_LIMITED) else PackageException(PackageErrorKind.ACCESS_DENIED)
            404 -> PackageException(PackageErrorKind.NOT_FOUND)
            else -> PackageException(PackageErrorKind.NETWORK, "HTTP ${response.status.value}")
        }
    }

    private fun parse(json: String): YamlNode = try {
        Yaml.default.parseToYamlNode(json)
    } catch (e: Exception) {
        throw PackageException(PackageErrorKind.NETWORK, "invalid response", e)
    }

    private fun YamlNode.node(key: String): YamlNode? =
        (this as? YamlMap)?.entries?.entries?.firstOrNull { it.key.content == key }?.value

    private fun YamlNode.string(key: String): String? = (node(key) as? YamlScalar)?.content
}
