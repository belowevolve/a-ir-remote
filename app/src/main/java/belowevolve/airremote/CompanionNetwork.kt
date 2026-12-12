package belowevolve.airremote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import java.io.EOFException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

internal fun Context.hasCompanionPermission() =
    Build.VERSION.SDK_INT < 37 ||
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

// Android can keep mobile data as the default while the PC is reachable over local Wi-Fi.
@Suppress("DEPRECATION")
internal fun Context.companionNetwork(): Network? {
    val manager = getSystemService(ConnectivityManager::class.java)
    fun wifi(network: Network) =
        manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    return manager.activeNetwork?.takeIf(::wifi) ?: manager.allNetworks.firstOrNull(::wifi)
}

internal fun companionFailure(error: Exception): String = when {
    generateSequence<Throwable>(error) { it.cause }.any { it is CertificateException } ->
        "Сертификат ПК не совпадает. Отсканируй новый QR-код"
    error is SecurityException -> "Разреши доступ к устройствам поблизости"
    error is SocketException || error is SocketTimeoutException ->
        "ПК не отвечает. Проверь, что Air Companion запущен и оба устройства в одной сети"
    error is EOFException || error is SSLException ->
        "ПК закрыл соединение. Проверь QR-код в Air Companion"
    error is IllegalStateException -> error.message ?: "Компаньон недоступен"
    else -> "Не удалось подключиться к Air Companion"
}
