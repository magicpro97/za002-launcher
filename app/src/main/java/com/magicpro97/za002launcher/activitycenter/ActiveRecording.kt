package com.magicpro97.za002launcher.activitycenter

import android.net.Uri
import javax.inject.Inject
import javax.inject.Singleton

/** The video being written, which housekeeping must not prune. */
@Singleton
internal class ActiveRecording @Inject constructor() {
    // Access under the RECORDS lock, including insert and final publication.
    var uri: Uri? = null
}
