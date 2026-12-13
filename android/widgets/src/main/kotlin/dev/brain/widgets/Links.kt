package dev.brain.widgets

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Widgets and the tile open the app through its own `brain://` links, so this module
 * doesn't need to know about the app's screens.
 */
object Links {
    const val CAPTURE = "brain://capture"
    const val DAILY = "brain://daily"
    const val SEARCH = "brain://search"

    fun intent(context: Context, link: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(link))
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}
