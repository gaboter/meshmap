package app.meshmap.update

import android.content.Context
import android.content.pm.PackageInfo
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

/** Это наше приложение, и оно новее установленного. Подпись при установке проверит сам Android. */
public fun Context.isOurUpdate(file: File): Boolean {
    val found: PackageInfo = packageManager.getPackageArchiveInfo(file.path, 0) ?: return false
    val ours = packageManager.getPackageInfo(packageName, 0)
    return found.packageName == packageName &&
        PackageInfoCompat.getLongVersionCode(found) > PackageInfoCompat.getLongVersionCode(ours)
}
