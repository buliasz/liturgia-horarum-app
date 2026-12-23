// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum

import android.content.Context
import android.webkit.JavascriptInterface
import android.widget.Toast
import io.github.buliasz.liturgiahorarum.shared.SharedSettings

class WebAppInterface(private val mContext: Context, private val settings: SharedSettings) {
    @JavascriptInterface
    fun showToast(toast: String) {
        Toast.makeText(mContext, toast, Toast.LENGTH_SHORT).show()
    }

    /** Remembers the text chosen in a list of the prayer; called by the script of the page. */
    @JavascriptInterface
    fun saveTextChoice(key: String, optionId: String) = settings.setTextChoice(key, optionId)

    /** The remembered choice, or an empty text: the page may be older than the choice (e.g. after the screen is turned). */
    @JavascriptInterface
    fun getTextChoice(key: String): String = settings.getTextChoice(key).orEmpty()
}
