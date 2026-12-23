package com.gemi.viewer.storage

data class Server(
    val id: Long, val type: String, val name: String, val host: String, val port: Int = 0,
    /** WebDAV 기본 경로 */
    val path: String = "", val https: Boolean = false,
    val domain: String = "", val user: String = "", val password: String = "",
) {
    val uri get() = "$type://$id"
}
