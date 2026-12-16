package de.kjell.zencompanion.ui.browser

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import de.kjell.zencompanion.MainActivity
import de.kjell.zencompanion.R

/**
 * Keeps the process alive while a page is playing: a video, a radio, a podcast.
 *
 * Android treats the app as gone once it leaves the foreground, and a page's
 * sound stops when the process is reclaimed. A foreground service of the media
 * playback type says the app is still doing something the reader asked for, and
 * gives them a notification to come back to the page or to stop it. Started and
 * stopped by [BackgroundPlayback]; nothing else talks to it.
 */
class MediaPlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    // The type is an int constant, inlined at compile time; ServiceCompat drops
    // it below Android 10, where startForeground has no type to pass.
    @SuppressLint("InlinedApi")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The notification's own Pause: a stop that also silences the page.
        if (intent?.action == ACTION_PAUSE) {
            BackgroundPlayback.pauseAll()
            stopSelf()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: getString(R.string.launcher_label)
        // A private page's title never reaches the lock screen.
        val isPrivate = intent?.getBooleanExtra(EXTRA_PRIVATE, false) == true
        createChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(if (isPrivate) getString(R.string.launcher_label) else title, isPrivate),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // No service is left to stop; the page keeps its own state.
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun notification(title: String, isPrivate: Boolean): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.zen_video)
            .setContentTitle(title)
            .setContentText(getString(R.string.browser_media_playing))
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        if (isPrivate) {
            // A private page's title stays on the phone: the lock screen gets
            // the app's name and nothing that names what is playing.
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            builder.setPublicVersion(genericNotification())
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }
        // minSdk 26: an action's icon is optional there, and the system draws none.
        builder.addAction(0, getString(R.string.browser_media_pause), pausePlayback())
        return builder.build()
    }

    /** What a locked phone shows over a private page's playback. */
    private fun genericNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.zen_video)
            .setContentTitle(getString(R.string.launcher_label))
            .setContentText(getString(R.string.browser_media_playing))
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

    private fun openApp(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun pausePlayback(): PendingIntent {
        val intent = Intent(this, MediaPlaybackService::class.java).setAction(ACTION_PAUSE)
        return PendingIntent.getService(
            this,
            REQUEST_PAUSE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.browser_media_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.browser_media_channel_description)
                setShowBadge(false)
            },
        )
    }

    companion object {
        private const val CHANNEL_ID = "browser_playback"
        private const val NOTIFICATION_ID = 119
        private const val REQUEST_OPEN = 0
        private const val REQUEST_PAUSE = 1
        private const val ACTION_PAUSE = "de.kjell.zencompanion.action.PAUSE_PLAYBACK"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_PRIVATE = "private"

        /** The start the service is given when a page begins to play. */
        fun startIntent(context: Context, title: String, isPrivate: Boolean): Intent =
            Intent(context, MediaPlaybackService::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_PRIVATE, isPrivate)

        /** The stop, which matches the start with no action of its own. */
        fun intent(context: Context): Intent = Intent(context, MediaPlaybackService::class.java)
    }
}
