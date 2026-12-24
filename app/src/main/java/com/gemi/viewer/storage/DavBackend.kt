package com.gemi.viewer.storage

import android.util.Xml
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.channels.SeekableByteChannel
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class DavBackend(private val server: Server) : Backend {
    private val base = "dav://${server.id}"
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { c ->
            val r = c.request().newBuilder()
            if (server.user.isNotBlank()) r.header("Authorization", Credentials.basic(server.user, server.password, Charsets.UTF_8))
            c.proceed(r.build())
        }.build()

    private fun url(uri: String, dir: Boolean = false): HttpUrl {
        val b = HttpUrl.Builder().scheme(if (server.https) "https" else "http").host(server.host)
        if (server.port > 0) b.port(server.port)
        (server.path.split('/') + uri.removePrefix(base).split('/')).filter { it.isNotEmpty() }.forEach { b.addPathSegment(it) }
        if (dir) b.addPathSegment("")
        return b.build()
    }

    private fun run(req: Request): Response {
        val r = http.newCall(req).execute()
        if (r.isSuccessful) return r
        r.close()
        throw StorageException(when (r.code) {
            401, 403 -> "접근이 거부되었습니다 (${r.code})"
            404 -> "찾을 수 없습니다"
            412 -> "이미 있는 이름입니다"
            else -> "서버 오류 ${r.code}"
        })
    }

    private fun propfind(uri: String, depth: Int, dir: Boolean): List<Pair<HttpUrl, Item>> {
        val u = url(uri, dir)
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"""
        val req = Request.Builder().url(u).header("Depth", "$depth").method("PROPFIND", body.toRequestBody("application/xml".toMediaType())).build()
        return run(req).use { r ->
            val out = ArrayList<Pair<HttpUrl, Item>>()
            val x = Xml.newPullParser()
            x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            x.setInput(r.body!!.byteStream(), null)
            var href = ""; var isDir = false; var size = 0L; var time = 0L
            while (x.next() != XmlPullParser.END_DOCUMENT) {
                if (x.eventType == XmlPullParser.START_TAG) when (x.name) {
                    "response" -> { href = ""; isDir = false; size = 0; time = 0 }
                    "href" -> if (href.isEmpty()) href = x.nextText().trim()
                    "collection" -> isDir = true
                    "getcontentlength" -> size = x.nextText().trim().toLongOrNull() ?: 0
                    "getlastmodified" -> time = date(x.nextText())
                } else if (x.eventType == XmlPullParser.END_TAG && x.name == "response") {
                    val h = r.request.url.resolve(href) ?: continue
                    val name = h.pathSegments.lastOrNull { it.isNotEmpty() } ?: continue
                    out += h to Item(uri, name, isDir, size, time)
                }
            }
            out
        }
    }

    private fun date(s: String) = runCatching { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(s.trim())!!.time }.getOrDefault(0)

    override fun list(uri: String): List<Item> {
        val self = url(uri).pathSegments.filter { it.isNotEmpty() }
        return propfind(uri, 1, true)
            .filter { (h, i) -> h.pathSegments.filter { it.isNotEmpty() } != self && '/' !in i.name && i.name != ".." && i.name != "." }
            .map { (_, i) -> i.copy(uri = Paths.child(uri, i.name)) }
    }

    override fun stat(uri: String): Item? = try {
        propfind(uri, 0, false).firstOrNull()?.second?.copy(uri = uri, name = Paths.name(uri))
    } catch (e: StorageException) {
        if (e.message == "찾을 수 없습니다") null else throw e
    }

    override fun open(uri: String): InputStream = run(Request.Builder().url(url(uri)).build()).body!!.byteStream()

    override fun channel(uri: String, block: Int): SeekableByteChannel {
        val u = url(uri)
        val size = run(Request.Builder().url(u).head().build()).use { it.header("Content-Length")?.toLongOrNull() }
            ?: stat(uri)?.size ?: throw StorageException("파일 크기를 알 수 없습니다")
        return BlockChannel(size, { pos, buf ->
            run(Request.Builder().url(u).header("Range", "bytes=$pos-${pos + buf.size - 1}").header("Accept-Encoding", "identity").build()).use { r ->
                if (r.code != 206) throw StorageException("서버가 부분 읽기를 지원하지 않습니다")
                val s = r.body!!.byteStream()
                var n = 0
                while (n < buf.size) { val k = s.read(buf, n, buf.size - n); if (k < 0) break; n += k }
                n
            }
        }, {}, block)
    }

    override fun create(uri: String): OutputStream {
        if (stat(uri) != null) throw StorageException("이미 있는 이름입니다: ${Paths.name(uri)}")
        val source = PipedInputStream(256 * 1024)
        val sink = PipedOutputStream(source)
        val done = CompletableFuture<Unit>()
        Thread {
            try {
                val body = object : RequestBody() {
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun isOneShot() = true
                    override fun writeTo(s: BufferedSink) {
                        val b = ByteArray(64 * 1024)
                        while (true) { val n = source.read(b); if (n < 0) break; s.write(b, 0, n) }
                    }
                }
                run(Request.Builder().url(url(uri)).put(body).build()).close()
                done.complete(Unit)
            } catch (e: Throwable) { done.completeExceptionally(e) } finally { source.close() }
        }.start()
        return object : OutputStream() {
            override fun write(b: Int) = sink.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = try { sink.write(b, off, len) } catch (e: java.io.IOException) { finish(); throw e }
            override fun close() { sink.close(); finish() }
            private fun finish() { try { done.get() } catch (e: ExecutionException) { throw StorageException(e.cause?.message ?: "업로드 실패", e.cause) } }
        }
    }

    override fun mkdir(uri: String) = run(Request.Builder().url(url(uri, true)).method("MKCOL", null).build()).close()
    override fun delete(item: Item) = run(Request.Builder().url(url(item.uri, item.isDir)).delete().build()).use {
        if (it.code == 207) throw StorageException("일부 파일을 삭제하지 못했습니다")
    }
    override fun rename(from: Item, toUri: String) = run(
        Request.Builder().url(url(from.uri, from.isDir)).method("MOVE", null)
            .header("Destination", url(toUri, from.isDir).toString()).header("Overwrite", "F").build()
    ).use { if (it.code == 207) throw StorageException("일부 파일을 이동하지 못했습니다") }
}
