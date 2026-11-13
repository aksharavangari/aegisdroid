package org.aegisdroid.app.adblock

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Optional, opt-in promotional notification filter.
 *
 * SAFETY: Disabled by default. Only active when user explicitly enables it in
 * AegisDroid settings AND grants Notification Listener access in system settings.
 * Never removes calls, messages, banking, OTP, security, or other critical notifications.
 * Conservative keyword-based filtering for obvious promotional content only.
 * Limitations: cannot perfectly classify notifications; may miss or misclassify.
 */
class PromotionalNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "AegisNotifFilter"
        @Volatile var enabled: Boolean = false
        // Conservative promotional keywords (English + common). Users should review behavior.
        private val PROMO_KEYWORDS = listOf(
            "sale", "discount", "offer", "promo", "deal", "cashback", "coupon",
            "limited time", "buy now", "shop now", "special offer"
        )
        // Apps/packages that should never be filtered (essential/critical)
        private val PROTECTED_PACKAGES = setOf(
            "com.android.phone", "com.google.android.dialer", "com.android.mms",
            "com.google.android.apps.messaging", "com.whatsapp", "org.telegram.messenger",
            "com.android.server.telecom", "com.android.systemui",
            "com.google.android.gms", "com.android.settings"
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val isEnabled = enabled || try {
            applicationContext.getSharedPreferences("aegis_settings", MODE_PRIVATE)
                .getBoolean("notif_filter_enabled", false)
        } catch (_: Exception) { false }
        if (!isEnabled || sbn == null) return
        try {
            val pkg = sbn.packageName ?: return
            if (pkg in PROTECTED_PACKAGES) return
            if (pkg.startsWith("com.google.android.apps.wallet") ||
                pkg.contains("bank", true) || pkg.contains("banking", true) ||
                pkg.contains("authenticator", true) || pkg.contains("otp", true)) return

            val notification = sbn.notification ?: return
            val extras = notification.extras
            val title = extras?.getCharSequence("android.title")?.toString()?.lowercase() ?: ""
            val text = extras?.getCharSequence("android.text")?.toString()?.lowercase() ?: ""
            val bigText = extras?.getCharSequence("android.bigText")?.toString()?.lowercase() ?: ""
            val content = "$title $text $bigText"

            // Only filter if clearly promotional and not from critical categories
            val isPromo = PROMO_KEYWORDS.any { content.contains(it) }
            val isCritical = content.contains("otp") || content.contains("verification") ||
                content.contains("security alert") || content.contains("payment") ||
                content.contains("transaction") || content.contains("incoming call") ||
                content.contains("missed call")

            if (isPromo && !isCritical) {
                // Cancel only this promotional notification; never cancel ongoing/critical system ones
                if (!sbn.isOngoing) {
                    cancelNotification(sbn.key)
                    Log.i(TAG, "Filtered promotional notification from $pkg")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Notification filter error", e)
        }
    }
}
