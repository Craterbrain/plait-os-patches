package app.plait.calendar

import android.accounts.Account
import android.accounts.AccountManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars

/** An account on the phone whose calendars Android can sync, and whether calendar sync is on for it. */
data class CalendarAccount(val account: Account, val kind: String, val syncing: Boolean)

/**
 * The phone's own accounts for calendars. Calendars are synced by the app that owns an account type (its sync adapter
 * for the calendar provider); this app only switches that sync on and reads the calendars it fills in.
 *
 * Android shows an app only the accounts it was given: the system account picker ([chooseIntent]) lists every account on
 * the phone without a permission, and the one picked becomes visible to this app from then on.
 */
object CalendarAccounts {
    private const val AUTHORITY = CalendarContract.AUTHORITY
    private const val GOOGLE = "com.google"

    /**
     * Google accounts signed in by Google's own services or by a microG fork: ReVanced GmsCore
     * (app.revanced.android.gms) uses the account type "app.revanced". Neither syncs calendars here (GmsCore has only a
     * contacts sync adapter), so their calendars go through DAVx⁵'s Google sign-in with the address filled in.
     */
    val GOOGLE_TYPES = setOf(GOOGLE, "app.revanced")

    /** Account types some installed app can sync calendars for. */
    fun calendarTypes(): Set<String> = ContentResolver.getSyncAdapterTypes()
        .filter { it.authority == AUTHORITY && it.isUserVisible }
        .map { it.accountType }
        .toSet()

    /** Whether a Google account's calendars can sync here: the sync adapter comes with Google Calendar. */
    fun googleSyncAvailable() = GOOGLE in calendarTypes()

    /**
     * The calendar accounts on the phone: those Android shows this app (picked once in the account picker) and those
     * that already have calendars in the calendar provider. DAVx⁵ doesn't share its accounts with other apps, so its
     * accounts are found through their calendars.
     */
    fun list(context: Context): List<CalendarAccount> {
        val types = calendarTypes()
        val visible = AccountManager.get(context).accounts.filter { it.type in types }
        val withCalendars = runCatching {
            context.contentResolver.query(
                Calendars.CONTENT_URI, arrayOf(Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE),
                "${Calendars.ACCOUNT_TYPE} != ?", arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL), null,
            )?.use { rows ->
                buildSet { while (rows.moveToNext()) add(Account(rows.getString(0), rows.getString(1))) }
            }.orEmpty()
        }.getOrDefault(emptySet())
        return (visible + withCalendars).distinct()
            .filter { it.type in types }
            .map { CalendarAccount(it, kind(context, it.type), runCatching { syncing(it) }.getOrDefault(false)) }
            .sortedWith(compareBy({ it.kind }, { it.account.name }))
    }

    fun syncing(account: Account) =
        ContentResolver.getIsSyncable(account, AUTHORITY) > 0 && ContentResolver.getSyncAutomatically(account, AUTHORITY)

    /** Switches calendar sync for [account] on (and syncs now) or off. */
    fun setSyncing(context: Context, account: Account, on: Boolean) {
        if (on) {
            if (ContentResolver.getIsSyncable(account, AUTHORITY) <= 0) ContentResolver.setIsSyncable(account, AUTHORITY, 1)
            ContentResolver.setSyncAutomatically(account, AUTHORITY, true)
            showCalendars(context, account)
            syncNow(account)
        } else {
            ContentResolver.setSyncAutomatically(account, AUTHORITY, false)
        }
    }

    fun syncNow(account: Account) {
        ContentResolver.requestSync(account, AUTHORITY, Bundle().apply {
            putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
            putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
        })
    }

    /**
     * Turns on syncing and showing for the calendars the account already has (some providers sync only the main
     * calendar until asked). Calendars that arrive with a later sync keep the provider's own defaults.
     */
    private fun showCalendars(context: Context, account: Account) {
        runCatching {
            context.contentResolver.update(
                Calendars.CONTENT_URI,
                ContentValues().apply { put(Calendars.SYNC_EVENTS, 1); put(Calendars.VISIBLE, 1) },
                "${Calendars.ACCOUNT_NAME} = ? AND ${Calendars.ACCOUNT_TYPE} = ?",
                arrayOf(account.name, account.type),
            )
        }
    }

    /**
     * The system picker for an account already on the phone. It shows only names, and other apps' accounts often use the
     * same email (three identical rows on the user's phone), so it lists only the types that can sync calendars, plus
     * Google so a Google account can be explained when its calendar sync isn't installed.
     */
    fun chooseIntent(): Intent = AccountManager.newChooseAccountIntent(
        null, null, (calendarTypes() + GOOGLE_TYPES).toTypedArray(), "Pick the account whose calendars to show", null, null, null,
    )

    /** Android's "add account" screen, limited to the types that can sync calendars (when any can). */
    fun addIntent(): Intent = Intent(android.provider.Settings.ACTION_ADD_ACCOUNT).apply {
        val types = calendarTypes()
        if (types.isNotEmpty()) putExtra(android.provider.Settings.EXTRA_ACCOUNT_TYPES, types.toTypedArray())
    }

    /** What happened after the user picked an account; null when the pick was cancelled. */
    fun picked(context: Context, data: Intent?): String? {
        val name = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) ?: return null
        val type = data.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE) ?: return null
        val account = Account(name, type)
        if (type !in calendarTypes()) {
            // A Google account (Google's or ReVanced GmsCore's): DAVx⁵ signs in to Google Calendar with this address
            if (type in GOOGLE_TYPES && davx5Installed(context)) {
                context.startActivity(davx5Login(Provider.Google, email = name))
                return "In DAVx⁵, tap Google: $name is filled in. Sign in, tick the calendars to show, and they appear here after the first sync."
            }
            return if (type in GOOGLE_TYPES) {
                "$name is on this phone, but nothing here can sync Google calendars yet. Google's calendar sync comes " +
                    "with the Google Calendar app: install it (it can stay unused), then pick the account again. DAVx⁵ " +
                    "can sync Google and other CalDAV calendars instead."
            } else {
                "${kind(context, type)} ($name) can't sync calendars on this phone: no installed app syncs calendars for it."
            }
        }
        setSyncing(context, account, true)
        return "Syncing calendars for $name. They appear here once the first sync finishes."
    }

    // ------------------------------------------------------------------ DAVx⁵ (CalDAV), built into PlaitOS

    const val DAVX5 = "at.bitfire.davdroid"
    private const val DAVX5_LOGIN = "at.bitfire.davdroid.ui.setup.LoginActivity"
    private const val DAVX5_ACCOUNTS = "at.bitfire.davdroid.ui.AccountsActivity"

    fun davx5Installed(context: Context) = runCatching { context.packageManager.getPackageInfo(DAVX5, 0) }.isSuccess

    /** Where a new account lives: DAVx⁵ finds the CalDAV server from these (its LoginActivity's documented inputs). */
    enum class Provider(val title: String, val hint: String) {
        Google("Google", "In DAVx⁵ tap Google, then sign in with your Google account."),
        ICloud("iCloud", "Sign in with your Apple ID and an app-specific password (appleid.apple.com → Sign-In and Security)."),
        Nextcloud("Nextcloud", "Your server's address, then sign in in the browser."),
        Fastmail("Fastmail", "Sign in with your Fastmail address and an app password."),
        Other("Other", "Your email address, or your CalDAV server's address."),
    }

    /** DAVx⁵'s login for [provider]; [input] is the server (Nextcloud) or the email or server address (Other). */
    fun davx5Login(provider: Provider, input: String = "", email: String? = null): Intent {
        val intent = Intent().setClassName(DAVX5, DAVX5_LOGIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // DAVx⁵'s Google page fills its address from the login's user name (else from a com.google account it can see)
        if (email != null) intent.putExtra("username", email)
        val value = input.trim()
        return when (provider) {
            // No intent preselects Google: DAVx⁵ opens on its login types, where Google is one tap
            Provider.Google -> intent
            Provider.ICloud -> intent.setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse("caldavs://caldav.icloud.com/"))
            Provider.Fastmail -> intent.setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse("caldavs://caldav.fastmail.com/dav/"))
            Provider.Nextcloud -> intent.putExtra("loginFlow", 1).putExtra("url", serverUrl(value))
            Provider.Other ->
                if (value.contains('@') && !value.contains('/')) intent.setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse("mailto:$value"))
                else intent.setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse(serverUrl(value)))
        }
    }

    /** DAVx⁵'s own account list (calendars to sync, settings). */
    fun davx5Accounts(): Intent = Intent().setClassName(DAVX5, DAVX5_ACCOUNTS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun serverUrl(input: String) = if (input.startsWith("http://") || input.startsWith("https://")) input else "https://$input"

    /** The account type's name as its app labels it ("Google", "Exchange", …). */
    fun kind(context: Context, type: String): String {
        val description = AccountManager.get(context).authenticatorTypes.firstOrNull { it.type == type }
            ?: return type
        return runCatching {
            context.packageManager.getResourcesForApplication(description.packageName).getString(description.labelId)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: type
    }
}
