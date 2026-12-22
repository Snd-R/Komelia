package snd.komelia.http

import kotlinx.io.IOException

// The browser does not expose the kind of connection error, so any IOException counts.
internal actual fun Throwable.isConnectivityError(): Boolean = this is IOException

internal actual fun Throwable.isPermanentIoError(): Boolean = false
