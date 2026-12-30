package com.flipos.launcher.util

/** Built-in targets occupy names that cannot be flattened Android components.
 * Null remains the historical profile default; persisted app keys are untouched. */
internal object HomeSoftKeyTarget {
    const val NOTICES = "@notices"
    const val CONTACTS = "@contacts"
    const val CONTROL_CENTER = "@control-center"

    fun resolve(stored: String?, right: Boolean, f21: Boolean): String =
        stored ?: if (!right) NOTICES else if (f21) CONTROL_CENTER else CONTACTS
}
