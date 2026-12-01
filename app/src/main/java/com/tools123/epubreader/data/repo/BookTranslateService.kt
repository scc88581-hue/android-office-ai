package com.tools123.epubreader.data.repo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.tools123.epubreader.data.offline.AiPriority
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BookTranslateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val bookId = intent?.getStringExtra(EXTRA_BOOK).orEmpty()
        val language = intent?.getStringExtra(EXTRA_LANGUAGE).orEmpty()
        if (bookId.isBlank() || language.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannel()
        val notification = notification(getString(R.string.shelf_translating_book, ""), 0, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        val tasks = (application as Tools123ReaderApp).container.bookTasks
        scope.launch {
            val job = tasks.start(bookId, language)
            val observer = launch {
                combine(tasks.tasks, AiPriority.scheduler.powerBlocked) { map, blocked -> map[bookId] to blocked }
                    .collect { (current, blocked) ->
                    val task = current ?: return@collect
                    val stage = if (blocked && (task.running || task.queued || task.foregroundPaused)) "电量低已暂停" else task.stage
                    getSystemService(NotificationManager::class.java).notify(
                        NOTIFICATION_ID, notification(task.title, task.done, task.total, stage),
                    )
                }
            }
            job?.join()
            observer.cancel()
            if (tasks.tasks.value.values.none { it.running || it.queued || it.foregroundPaused }) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL, getString(R.string.settings_page_tasks), NotificationManager.IMPORTANCE_LOW)
        manager.createNotificationChannel(channel)
    }

    private fun notification(title: String, done: Int, total: Int, stage: String? = null): Notification {
        val text = stage ?: if (total > 0) getString(R.string.shelf_task_progress, done, total) else title
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.ifBlank { getString(R.string.shelf_menu_translate_all) })
            .setContentText(text)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "book-translate"
        private const val NOTIFICATION_ID = 42
        private const val EXTRA_BOOK = "bookId"
        private const val EXTRA_LANGUAGE = "language"

        fun start(context: Context, bookId: String, language: String) {
            val intent = Intent(context, BookTranslateService::class.java)
                .putExtra(EXTRA_BOOK, bookId)
                .putExtra(EXTRA_LANGUAGE, language)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
