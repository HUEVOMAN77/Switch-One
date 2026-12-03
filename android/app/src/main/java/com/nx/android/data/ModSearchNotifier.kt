package com.nx.android.data

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.nx.android.MainActivity
import com.nx.android.app.GameShortcuts
import com.nx.android.R
import com.nx.android.domain.ModSourceId
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The system notification for the mod search (Fase 7b of "Fases 1 a
 * 10", Parte B): when the automatic search finds something, the
 * player is told even outside the app. Tapping opens the game's
 * detail ([MainActivity.EXTRA_TITLE_ID]). One notification per game
 * (the Title ID's hash is its id): a new find for the same game
 * replaces the old one. The in-app notice in the detail stays as the
 * fallback when notifications are off.
 */
interface ModSearchNotifier {

    /**
     * Tells the player the search found [totalFound] results for
     * [gameName], the first from [firstSource]. Does nothing when the
     * system does not let the app show notifications.
     */
    fun notifyFound(titleId: String, gameName: String, totalFound: Int, firstSource: ModSourceId)

    companion object {
        /** A notifier that tells nobody (pruebas y valor por defecto del ViewModel). */
        fun noop(): ModSearchNotifier = object : ModSearchNotifier {
            override fun notifyFound(
                titleId: String,
                gameName: String,
                totalFound: Int,
                firstSource: ModSourceId,
            ) {
            }
        }
    }
}

class SystemModSearchNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val locale: AppLocale,
) : ModSearchNotifier {

    override fun notifyFound(titleId: String, gameName: String, totalFound: Int, firstSource: ModSourceId) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!notificationsAllowed(manager)) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                locale.str(R.string.modsearch_notify_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        val tap = Intent(context, MainActivity::class.java)
            .putExtra(GameShortcuts.EXTRA_TITLE_ID, titleId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context,
            titleId.hashCode(),
            tap,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(gameName)
            .setContentText(
                locale.str(
                    R.string.modsearch_notify_text,
                    totalFound.toString(),
                    firstSource.domain,
                ),
            )
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(titleId.hashCode(), notification) }
    }

    /**
     * Whether the system lets the app show notifications: the player's
     * own switch. The app targets SDK 28, so on Android 13+ the
     * notification permission is granted by itself (no runtime prompt
     * is asked here); when the player turned notifications off, the
     * in-app notice in the detail is still there, and nothing breaks.
     */
    private fun notificationsAllowed(manager: NotificationManager): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) return false
        }
        return manager.areNotificationsEnabled()
    }

    companion object {
        /** The notification channel for "a translation or mod was found". */
        const val CHANNEL_ID = "modsearch_found"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ModSearchNotifierModule {

    @Binds
    @Singleton
    abstract fun bindModSearchNotifier(
        impl: SystemModSearchNotifier,
    ): ModSearchNotifier
}
