package com.domenota.medialoader.data.download

import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import java.security.cert.CertificateException

/**
 * Small offline classifier for connectivity failures observed during HitMoz
 * transfers. It never treats a transport error as proof of censorship,
 * a defective CDN, or a specific VPN configuration.
 */
internal object HitMozNetworkFailure {
    enum class Kind(val logName: String) {
        DNS("DNS_LOOKUP_FAILED"),
        TIMEOUT("NETWORK_TIMEOUT"),
        TLS_TIMEOUT("TLS_TIMEOUT"),
        TLS_HANDSHAKE("TLS_HANDSHAKE_FAILED"),
        RESET("CONNECTION_RESET"),
        OTHER("OTHER_IO"),
    }

    fun classify(error: Throwable): Kind {
        var cause: Throwable? = error
        var timeout = false
        var reset = false
        var tls = false
        var certificate = false
        val seen = HashSet<Throwable>()
        repeat(12) {
            val current = cause ?: return@repeat
            if (!seen.add(current)) return@repeat
            val description = current.message.orEmpty()
            if (current is UnknownHostException ||
                description.contains("ERR_NAME_NOT_RESOLVED", ignoreCase = true) ||
                description.contains("ERR_DNS_TIMED_OUT", ignoreCase = true) ||
                description.contains("EAI_NONAME", ignoreCase = true)
            ) {
                return Kind.DNS
            }
            if (current is SSLPeerUnverifiedException || current is CertificateException ||
                description.contains("ERR_CERT_", ignoreCase = true)) certificate = true
            if (current is SSLException || current is SSLPeerUnverifiedException ||
                description.contains("SSL handshake", ignoreCase = true) ||
                description.contains("TLS handshake", ignoreCase = true) ||
                description.contains("ERR_SSL_", ignoreCase = true) ||
                description.contains("ERR_CERT_", ignoreCase = true)) tls = true
            if (current is SocketTimeoutException ||
                description.contains("ERR_TIMED_OUT", ignoreCase = true) ||
                description.contains("timed out", ignoreCase = true)
            ) timeout = true
            if ((current is SocketException && description.contains("reset", ignoreCase = true)) ||
                description.contains("ERR_CONNECTION_RESET", ignoreCase = true) ||
                description.contains("Connection reset", ignoreCase = true)
            ) reset = true
            cause = current.cause
        }
        return when {
            certificate -> Kind.TLS_HANDSHAKE
            timeout && tls -> Kind.TLS_TIMEOUT
            tls -> Kind.TLS_HANDSHAKE
            timeout -> Kind.TIMEOUT
            reset -> Kind.RESET
            else -> Kind.OTHER
        }
    }

    /** A failed connection, not an HTTP rejection or invalid MP3 response. */
    fun isNetworkFailure(kind: Kind): Boolean = kind in setOf(Kind.DNS, Kind.TIMEOUT, Kind.TLS_TIMEOUT, Kind.RESET)

    fun failedMessage(kinds: Set<Kind>): String {
        if (kinds.isEmpty()) return "Не удалось начать загрузку после нескольких попыток. Повтори позже."
        return when {
            kinds == setOf(Kind.DNS) ->
                "Не удалось определить сетевой адрес сервера MP3. Проверь подключение и попробуй позже."
            kinds == setOf(Kind.TIMEOUT) ->
                "Сервер MP3 не ответил за отведённое время. Повтори позже."
            kinds == setOf(Kind.TLS_TIMEOUT) ->
                "Не удалось завершить защищённое соединение с сервером MP3 вовремя. Повтори позже."
            kinds == setOf(Kind.TLS_HANDSHAKE) ->
                "Защищённое соединение с сервером MP3 не установлено. Проверка TLS не отключена."
            kinds.all { it == Kind.TIMEOUT || it == Kind.TLS_TIMEOUT } ->
                "Соединение с сервером MP3 не установлено вовремя. Повтори позже или проверь подключение."
            kinds == setOf(Kind.RESET) ->
                "Сетевое соединение было сброшено. Попробуй позже."
            else ->
                "Не удалось подключиться к серверу MP3 после нескольких попыток. Проверьте расширенный журнал."
        }
    }
}
