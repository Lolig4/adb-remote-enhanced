package com.jcapps.adbremote.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/** A newer release of this app on GitHub. */
@Parcelize
data class AppUpdate(
    val version: String,
    val title: String,
    /** Release notes (Markdown). */
    val notes: String,
    /** The app's APK, or the release page when the release has none. */
    val downloadUrl: String,
) : Parcelable
