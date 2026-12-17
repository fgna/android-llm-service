package de.fgna.androidllmservice

/**
 * Binder only marshals RemoteException and a fixed set of RuntimeExceptions.
 * Checked failures from capability discovery (IOException, SSLException,
 * JSONException) would otherwise escape the transaction handler and can
 * terminate the service process. Translate them into a Binder-supported
 * exception with a sanitized message.
 */
internal object CapabilityDiscoveryFailure {
    const val MESSAGE = "Agent capability discovery failed"

    fun translate(failure: Throwable): RuntimeException =
        failure as? SecurityException ?: IllegalStateException(MESSAGE)
}
