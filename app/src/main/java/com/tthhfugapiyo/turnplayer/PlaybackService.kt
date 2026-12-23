package com.tthhfugapiyo.turnplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PlaybackService : Service(), MediaPlayer.OnPreparedListener, MediaPlayer.OnCompletionListener, MediaPlayer.OnErrorListener, MediaPlayer.OnBufferingUpdateListener {

    private var mediaPlayer: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val binder = LocalBinder()

    // 再生中の回(同期ファイルに書く)
    var episode: SyncEpisode? = null
    private var prepared = false
    private val syncExecutor = Executors.newSingleThreadExecutor()

    var onPreparedCallback: (() -> Unit)? = null
    var onCompletionCallback: (() -> Unit)? = null
    var onErrorCallback: ((Int, Int) -> Unit)? = null
    var onBufferingUpdateCallback: ((Int) -> Unit)? = null

    inner class LocalBinder : Binder() {
        fun getService(): PlaybackService = this@PlaybackService
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    private fun createNotificationChannel() {
        val channelId = "playback_channel"
        val channel = NotificationChannel(
            channelId,
            "Media Playback",
            NotificationManager.IMPORTANCE_LOW
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(channel)
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TurnPlayer::PlaybackWakeLock").apply {
            acquire(4 * 60 * 60 * 1000L) // 4 hours max timeout safety
        }

        val wifiManager = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL, "TurnPlayer::WifiLock").apply {
            acquire()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, createNotification("再生中"))
        return START_NOT_STICKY
    }

    private fun createNotification(text: String): Notification {
        val channelId = "playback_channel"
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.baseline_play_arrow_24)
            .setOngoing(true)
            .build()
    }

    /** 現在の再生位置を端末内と同期ファイルに保存する */
    fun savePosition(msec: Int = currentPosition, wait: Boolean = false) {
        val current = episode ?: return
        val updated = System.currentTimeMillis() / 1000.0
        getSharedPreferences(PREFERENCE_KEY, Context.MODE_PRIVATE).edit()
            .putString(SAVE_POS, msec.toString())
            .putString(SAVE_UPDATED, updated.toString())
            .apply()
        val task = syncExecutor.submit {
            SyncFile.write(applicationContext, SyncPosition(current, msec / 1000.0, updated))
        }
        if (wait) {
            // プロセス終了前に書き終える
            try {
                task.get(3, TimeUnit.SECONDS)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun play(uri: Uri?, url: String?) {
        prepared = false
        try {
            if (mediaPlayer == null) {
                mediaPlayer = MediaPlayer()
            } else {
                mediaPlayer?.reset()
            }

            mediaPlayer?.apply {
                setOnPreparedListener(this@PlaybackService)
                setOnCompletionListener(this@PlaybackService)
                setOnErrorListener(this@PlaybackService)
                setOnBufferingUpdateListener(this@PlaybackService)

                if (uri != null) {
                    setDataSource(applicationContext, uri)
                } else if (url != null) {
                    setDataSource(url)
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun pause() {
        mediaPlayer?.let {
            if (it.isPlaying) {
                it.pause()
                savePosition()
            }
        }
    }

    fun start() {
        mediaPlayer?.let {
            if (!it.isPlaying) {
                it.start()
            }
        }
    }

    fun stop() {
        prepared = false
        mediaPlayer?.let {
            try {
                it.stop()
                it.reset()
            } catch (_: Exception) {}
        }
    }

    fun seekTo(msec: Int) {
        mediaPlayer?.seekTo(msec)
    }

    val isPlaying: Boolean
        get() = mediaPlayer?.isPlaying ?: false

    val currentPosition: Int
        get() = mediaPlayer?.currentPosition ?: 0

    val duration: Int
        get() = mediaPlayer?.duration ?: 0

    /** 読み込みが終わって再生位置が有効な状態か */
    val isPrepared: Boolean
        get() = prepared

    override fun onPrepared(mp: MediaPlayer?) {
        prepared = true
        onPreparedCallback?.invoke()
    }

    override fun onCompletion(mp: MediaPlayer?) {
        onCompletionCallback?.invoke()
    }

    override fun onError(mp: MediaPlayer?, what: Int, extra: Int): Boolean {
        onErrorCallback?.invoke(what, extra)
        return true
    }

    override fun onBufferingUpdate(mp: MediaPlayer?, percent: Int) {
        onBufferingUpdateCallback?.invoke(percent)
    }

    override fun onDestroy() {
        super.onDestroy()
        mediaPlayer?.release()
        mediaPlayer = null
        syncExecutor.shutdown()
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (isPlaying) {
            savePosition(wait = true)
        }
        stop()
        stopSelf()
    }
}
