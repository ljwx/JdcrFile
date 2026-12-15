package com.jdcr.jdcrfile.permission

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.jdcr.jdcrfile.util.JdcrFileLog
import com.jdcr.jdcrpermission.JdcrPermission
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.UUID

object JdcrFilePermissionUtils {

    /**
     * 检查是否已经拥有最高存储权限
     */
    fun hasMaxStoragePermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11 (API 30) 及以上，检查是否拥有 "所有文件访问" 权限
            Environment.isExternalStorageManager()
                .apply { JdcrFileLog.i("是否有所有文件权限:$this") }
        } else {
            // Android 10 及以下，检查传统读写权限
            val read = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            )
            val write = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
            (read == PackageManager.PERMISSION_GRANTED && write == PackageManager.PERMISSION_GRANTED).apply {
                JdcrFileLog.i(
                    "是否有读写文件权限:$this"
                )
            }
        }
    }

    /**
     * 发起最高权限请求
     * 注意：这里需要你传入处理回调的 Launcher，或者在 Activity 中直接调用
     */
    fun requestMaxStoragePermission(
        context: FragmentActivity,
        callback: () -> Unit
    ) {
        if (hasMaxStoragePermission(context)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            openStorageSettings(context, callback)
        } else {
            // Android 10 及以下：直接申请传统权限
            val legacyPermissions = arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
            JdcrPermission.Companion.with(context).permissions(legacyPermissions.toList()).request {
                callback()
            }
        }
    }


    private fun openStorageSettings(activity: FragmentActivity, callback: () -> Unit) {
        val request = object : DefaultLifecycleObserver {
            val launcher: androidx.activity.result.ActivityResultLauncher<Intent> =
                activity.activityResultRegistry.register(
                    "jdcr.storage.${UUID.randomUUID()}", ActivityResultContracts.StartActivityForResult()
                ) {
                    release()
                    callback()
                }

            fun release() {
                activity.lifecycle.removeObserver(this)
                launcher.unregister()
            }

            override fun onDestroy(owner: LifecycleOwner) = release()
        }
        activity.lifecycle.addObserver(request)
        try {
            val uri = Uri.parse("package:${activity.packageName}")
            try {
                request.launcher.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri))
            } catch (_: android.content.ActivityNotFoundException) {
                request.launcher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } catch (e: Exception) {
            request.release()
            throw e
        }
    }
}
