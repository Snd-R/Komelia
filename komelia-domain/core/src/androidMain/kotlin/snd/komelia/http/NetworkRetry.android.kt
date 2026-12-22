package snd.komelia.http

import java.io.EOFException
import java.io.FileNotFoundException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.nio.file.FileSystemException
import java.util.zip.ZipException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

// OkHttp's HTTP/2 stream and connection errors; matched by name to keep OkHttp's internal package out of the API.
private val okHttpConnectionErrors = setOf(
    "okhttp3.internal.http2.StreamResetException",
    "okhttp3.internal.http2.ConnectionShutdownException",
)

// SocketException covers ConnectException, NoRouteToHostException and connection resets.
internal actual fun Throwable.isConnectivityError(): Boolean =
    this is SocketException ||
            this is UnknownHostException ||
            this is SocketTimeoutException ||
            this is EOFException ||
            javaClass.name in okHttpConnectionErrors

// Untrusted or expired certificate, hostname mismatch, cleartext not permitted,
// a malformed response, and errors reading local (offline) book files.
internal actual fun Throwable.isPermanentIoError(): Boolean =
    this is SSLHandshakeException ||
            this is SSLPeerUnverifiedException ||
            this is UnknownServiceException ||
            this is ProtocolException ||
            this is FileSystemException ||
            this is FileNotFoundException ||
            this is ZipException
