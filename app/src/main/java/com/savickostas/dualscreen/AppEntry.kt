package com.savickostas.dualscreen

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.UserHandle

/** One launchable app (or one copy of it, if it also lives in a work profile / Secure Folder). */
data class AppEntry(
    val label: String,
    val component: ComponentName,
    val user: UserHandle,
    val icon: Drawable,
) {
    val key: String get() = component.flattenToString() + "#" + user.hashCode()
}

object AppLoader {
    /** Slow (loads every icon) — call it off the main thread. */
    fun load(context: Context): List<AppEntry> {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val result = mutableListOf<AppEntry>()
        for (user in launcherApps.profiles) {
            for (info in launcherApps.getActivityList(null, user)) {
                if (info.componentName.packageName == context.packageName) continue
                result += AppEntry(
                    label = info.label?.toString() ?: info.componentName.packageName,
                    component = info.componentName,
                    user = user,
                    icon = info.getBadgedIcon(0),
                )
            }
        }
        return result.sortedBy { it.label.lowercase() }
    }
}
