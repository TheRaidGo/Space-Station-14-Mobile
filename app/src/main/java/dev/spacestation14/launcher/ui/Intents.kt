package dev.spacestation14.launcher.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Requests to open a link, raised from the Linux guest and confirmed by the user in the UI. */
class OpenUrlRequests {
    private val _pending = MutableStateFlow<String?>(null)
    val pending = _pending.asStateFlow()

    fun request(url: String) {
        _pending.value = url
    }

    fun clear() {
        _pending.value = null
    }
}

fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app can open this link.", Toast.LENGTH_SHORT).show()
    }
}

fun connectToServer(context: Context, serverUri: String) {
    val normalized = when {
        serverUri.startsWith("ss14://") || serverUri.startsWith("ss14s://") -> serverUri
        else -> "ss14://$serverUri"
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(
            context,
            "No SS14 client is installed on this device to handle $normalized",
            Toast.LENGTH_LONG
        ).show()
    }
}