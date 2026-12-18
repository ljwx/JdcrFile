package com.jdcr.jdcrfile

import android.content.Context
import android.os.Environment
import com.jdcr.jdcrfile.util.JdcrFileLog
import java.io.File

object JdcrFileUtils {

    /** 传统存储路径不代表当前应用拥有读写权限。 */
    fun getExternalStorageDir(): String = Environment.getExternalStorageDirectory().absolutePath

    /** 仅统计系统返回的非空目录，不记录路径。 */
    fun getExternalFile(context: Context) {
        val count = context.getExternalFilesDirs(null).count { it != null }
        JdcrFileLog.i("应用外部目录数：$count")
    }

    fun getSystemCameraPath(): String = "${getExternalStorageDir()}/DCIM/Camera"

    fun test() {
        val count = File(getSystemCameraPath()).list()?.size
        JdcrFileLog.i(if (count == null) "无法列出相机目录" else "相机目录条目数：$count")
    }
}
