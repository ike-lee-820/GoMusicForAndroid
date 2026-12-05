package de.myocd.gomusic

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * 26.12.22：资料库「所有文件访问权限」的判定与申请。
 *
 * Android 11（API 30）起分区存储让 File API 读不到公共目录，
 * MediaStore 也只返回被 MediaScanner 索引过、且权限允许的文件。
 * 只有拿到 MANAGE_EXTERNAL_STORAGE（系统设置里的「所有文件访问权限」）
 * 才能真正遍历 /storage 下的全部卷。
 */
object StorageAccess {

    /** 普通媒体读权限：13+ 是 READ_MEDIA_AUDIO，6~12 是 READ_EXTERNAL_STORAGE */
    fun readPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 33)
        arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    fun readGranted(ctx: Context): Boolean =
        readPermissions().all {
            ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
        }

    /** 所有文件访问权限；Android 10 及以下靠普通读权限即可 */
    fun allFilesGranted(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else readGranted(ctx)

    /** 是否具备「完全扫描所有文件」的条件 */
    fun canScanAll(ctx: Context): Boolean =
        allFilesGranted(ctx) || (Build.VERSION.SDK_INT < 30 && readGranted(ctx))

    /** 跳转系统「所有文件访问权限」设置页 */
    fun allFilesIntent(ctx: Context): Intent =
        if (Build.VERSION.SDK_INT >= 30) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${ctx.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${ctx.packageName}"))
}
