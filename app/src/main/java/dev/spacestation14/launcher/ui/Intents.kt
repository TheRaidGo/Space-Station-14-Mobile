package dev.spacestation14.launcher.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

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