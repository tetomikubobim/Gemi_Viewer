package com.gemi.viewer.storage

import jcifs.CIFSContext
import jcifs.SmbConstants
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel
import java.util.Properties

class SmbBackend(private val server: Server) : Backend {
    private val base = "smb://${server.id}"
    private val ctx: CIFSContext by lazy {
        val p = Properties().apply {
            put("jcifs.smb.client.minVersion", "SMB202")
            put("jcifs.smb.client.maxVersion", "SMB311")
            put("jcifs.smb.client.responseTimeout", "15000")
            put("jcifs.smb.client.connTimeout", "8000")
            put("jcifs.smb.client.dfs.disabled", "true")
            put("jcifs.resolveOrder", "DNS")
        }
        val b = BaseContext(PropertyConfiguration(p))
        if (server.user.isBlank()) b.withGuestCrendentials()
        else b.withCredentials(NtlmPasswordAuthenticator(server.domain, server.user, server.password))
    }

    private fun file(uri: String, dir: Boolean = false): SmbFile {
        val path = uri.removePrefix(base).trim('/')
        val port = if (server.port > 0) ":${server.port}" else ""
        return SmbFile("smb://${server.host}$port/" + path + if (dir && path.isNotEmpty()) "/" else "", ctx)
    }

    override fun list(uri: String): List<Item> = file(uri, true).use { d ->
        d.listFiles().mapNotNull { f ->
            f.use {
                val share = it.type == SmbConstants.TYPE_SHARE
                if (!share && it.type != SmbConstants.TYPE_FILESYSTEM) return@mapNotNull null
                val name = it.name.trimEnd('/')
                val dir = share || it.isDirectory
                Item(Paths.child(uri, name), name, dir, if (dir) 0 else it.length(), if (share) 0 else it.lastModified())
            }
        }
    }

    override fun stat(uri: String): Item? = file(uri).use {
        if (!it.exists()) null else Item(uri, Paths.name(uri), it.isDirectory, if (it.isDirectory) 0 else it.length(), it.lastModified())
    }

    override fun open(uri: String): InputStream = file(uri).inputStream
    override fun channel(uri: String, block: Int): SeekableByteChannel {
        val raf = SmbRandomAccessFile(file(uri), "r")
        return BlockChannel(raf.length(), { pos, buf ->
            raf.seek(pos)
            var n = 0
            while (n < buf.size) {
                val r = raf.read(buf, n, buf.size - n)
                if (r <= 0) break
                n += r
            }
            n
        }, { raf.close() }, block)
    }

    override fun create(uri: String): OutputStream {
        val f = file(uri)
        if (f.exists()) throw StorageException("이미 있는 이름입니다: ${Paths.name(uri)}")
        return f.outputStream
    }

    override fun mkdir(uri: String) = file(uri, true).use { it.mkdir() }
    override fun delete(item: Item) = file(item.uri, item.isDir).use { it.delete() }
    override fun rename(from: Item, toUri: String) =
        file(from.uri, from.isDir).use { f -> file(toUri, from.isDir).use { f.renameTo(it) } }
}
