package com.jdcr.jdcrfile

import android.content.Context
import android.os.Environment
import com.jdcr.jdcrfile.util.JdcrFileLog
import java.io.File

object JdcrFileUtils {

    /** 传统存储路径不代表当前应用拥有读写权限。 */
    fun getExternalStorageDir(): String = Environment.getExternalStorageDirectory().absolutePath

    fun externalDirectoryCount(context: Context): Int = context.getExternalFilesDirs(null).count { it != null }

    /** 只记录可用目录数，避免输出私人路径。 */
    fun getExternalFile(context: Context) {
        JdcrFileLog.i("应用外部目录数：${externalDirectoryCount(context)}")
    }

    fun getSystemCameraPath(): String = "${getExternalStorageDir()}/DCIM/Camera"

    /** 手动诊断相机目录，只记录条目数或无法列出的状态。 */
    fun test() {
        val count = File(getSystemCameraPath()).list()?.size
        JdcrFileLog.i(if (count == null) "无法列出相机目录" else "相机目录条目数：$count")
    }
}
