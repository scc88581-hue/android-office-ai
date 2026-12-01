package com.tools123.epubreader.data.offline

import android.content.Context
import java.io.File

object ModelStorage {
    fun root(context: Context): File = (context.getExternalFilesDir("models") ?: File(context.filesDir, "models")).also { it.mkdirs() }
    fun directory(context: Context, category: String): File = File(root(context), category).also {
        val backup = File(it.parentFile, "$category.previous")
        if (!it.exists() && backup.exists()) check(backup.renameTo(it)) { "无法恢复原模型" }
        it.mkdirs()
    }

    private fun managedDirectories(dir: File) = listOf(dir, File(dir.parentFile, dir.name + ".previous"))

    fun installedBytes(dir: File): Long = managedDirectories(dir).sumOf { root ->
        root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun removeInstalled(dir: File) {
        // Clear the backup first so directory() cannot resurrect a removed model.
        for (root in managedDirectories(dir).asReversed()) {
            check(!root.exists() || root.deleteRecursively()) { "Could not remove model files" }
        }
        check(dir.mkdirs() || dir.isDirectory)
    }

    fun install(staged: File, target: File) {
        val backup = File(target.parentFile, "${target.name}.previous")
        if (backup.exists()) check(backup.deleteRecursively()) { "无法清理旧模型备份" }
        check(!target.exists() || target.renameTo(backup)) { "无法备份原模型" }
        if (!staged.renameTo(target)) {
            check(backup.renameTo(target)) { "无法恢复原模型，请重启应用" }
            error("无法安装自定义模型，已保留原模型")
        }
        // Keep the previous directory until the next successful installation.
    }

    // Rename on the same volume: no multi-GB copy on application startup.
    // Never overwrite a model or partial download already in the new directory.
    fun migrate(source: File, destination: File) {
        if (source.isFile && !destination.exists()) {
            destination.parentFile?.mkdirs()
            if (!source.renameTo(destination)) android.util.Log.w("ModelStorage", "Could not migrate ${source.name}")
        }
    }

    fun model(context: Context, category: String, name: String): File {
        val target = File(directory(context, category), name)
        val oldRoot = context.getExternalFilesDir("models") ?: context.filesDir
        migrate(File(oldRoot, name), target)
        migrate(File(oldRoot, "$name.part"), File(target.parentFile, "$name.part"))
        return target
    }

    fun ocr(context: Context): File {
        val target = directory(context, "ocr")
        val old = context.getExternalFilesDir("ocr") ?: File(context.filesDir, "ocr")
        old.listFiles()?.filter { it.isFile }?.forEach { migrate(it, File(target, it.name)) }
        return target
    }
}
