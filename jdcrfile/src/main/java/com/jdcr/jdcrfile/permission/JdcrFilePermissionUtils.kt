package com.jdcr.jdcrfile.permission

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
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
            read == PackageManager.PERMISSION_GRANTED && write == PackageManager.PERMISSION_GRANTED
        }
    }

    /** 已有权限直接返回。申请结束后需重新检查权限，回调不代表授权成功。 */
    fun requestMaxStoragePermission(
        context: FragmentActivity,
        callback: () -> Unit
    ) {
        if (hasMaxStoragePermission(context)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val uri = Uri.parse("package:${context.packageName}")
            launchRequest(
                context,
                ActivityResultContracts.StartActivityForResult(),
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri),
                callback,
                fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
        } else {
            launchRequest(
                context,
                ActivityResultContracts.RequestMultiplePermissions(),
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                callback,
            )
        }
    }

    private fun <I : Any, O> launchRequest(
        activity: FragmentActivity,
        contract: ActivityResultContract<I, O>,
        input: I,
        callback: () -> Unit,
        fallback: I? = null,
    ) {
        val request = object : DefaultLifecycleObserver {
            val launcher: ActivityResultLauncher<I> = activity.activityResultRegistry.register(
                "jdcr.storage.${UUID.randomUUID()}", contract,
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
            try {
                request.launcher.launch(input)
            } catch (missing: ActivityNotFoundException) {
                request.launcher.launch(fallback ?: throw missing)
            }
        } catch (failure: Exception) {
            request.release()
            throw failure
        }
    }
}
