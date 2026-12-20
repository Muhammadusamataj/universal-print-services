package app.uprint.android

import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.xml.sax.InputSource

class WebDavException(val code: Int, message: String?) : IOException("WebDAV $code: ${message ?: ""}")

/**
 * WebDAV adapter for the encrypted sync folder: PROPFIND to list, HEAD/GET/PUT/DELETE per file.
 * OkHttp is used because HttpURLConnection rejects the PROPFIND method.
 * The payloads are already encrypted by SyncEngine, so the server only sees ciphertext -
 * but use https:// so the credentials are protected too.
 */
class WebDavSyncStorage(
    baseUrl: String,
    private val username: String? = null,
    private val password: String? = null,
) : SyncStorage {
    private val root = baseUrl.trimEnd('/')
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun urlOf(name: String? = null): String =
        if (name == null) "$root/" else "$root/${URLEncoder.encode(name, "UTF-8").replace("+", "%20")}"

    private fun request(method: String, name: String? = null, body: RequestBody? = null, depth: String? = null): Request {
        val builder = Request.Builder().url(urlOf(name)).method(method, body)
        val user = username
        if (!user.isNullOrBlank()) builder.header("Authorization", Credentials.basic(user, password ?: ""))
        if (depth != null) builder.header("Depth", depth)
        return builder.build()
    }

    override fun list(): List<String> {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
            .toRequestBody("application/xml; charset=utf-8".toMediaType())
        client.newCall(request("PROPFIND", body = body, depth = "1")).execute().use { r ->
            if (!r.isSuccessful) throw WebDavException(r.code, r.message)
            return parseHrefs(r.body?.string() ?: "")
        }
    }

    override fun exists(name: String): Boolean =
        client.newCall(request("HEAD", name)).execute().use { it.isSuccessful }

    override fun read(name: String): InputStream {
        val response = client.newCall(request("GET", name)).execute()
        if (!response.isSuccessful) {
            val code = response.code
            val message = response.message
            response.close()
            if (code == 404) throw FileNotFoundException(name)
            throw WebDavException(code, message)
        }
        return response.body!!.byteStream()
    }

    override fun write(name: String, write: (OutputStream) -> Unit) {
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                sink.outputStream().use(write)
            }
        }
        client.newCall(request("PUT", name, body)).execute().use { r ->
            if (!r.isSuccessful) throw WebDavException(r.code, r.message)
        }
    }

    override fun delete(name: String) {
        client.newCall(request("DELETE", name)).execute().use { r ->
            if (!r.isSuccessful && r.code != 404) throw WebDavException(r.code, r.message)
        }
    }

    /** Extracts the file names from a PROPFIND multistatus, skipping the collection itself. */
    internal fun parseHrefs(xml: String): List<String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val nodes = doc.getElementsByTagNameNS("*", "href")
        val out = mutableListOf<String>()
        for (i in 0 until nodes.length) {
            val href = nodes.item(i).textContent.trim()
            if (href.endsWith("/")) continue
            val name = URLDecoder.decode(href.substringAfterLast('/'), "UTF-8")
            if (name.isNotBlank()) out += name
        }
        return out.distinct()
    }
}
