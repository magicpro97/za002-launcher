package com.magicpro97.za002launcher.data.network

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.magicpro97.za002launcher.data.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject
import javax.inject.Singleton

/** Public SDK read-only observations. No setting, radio, role, permission, or connection writes. */
internal class AndroidNetworkCapabilityReader(private val context: Context) {
    private fun permission(name: String) = readFlag {
        context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    }

    fun wifi(): WifiAudit {
        val hardware = readFlag { context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI) }
        val readPermission = permission(Manifest.permission.ACCESS_WIFI_STATE)
        val changePermission = permission(Manifest.permission.CHANGE_WIFI_STATE)
        val systemApp = readFlag {
            context.applicationInfo.flags and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        }
        val owner = readFlag {
            context.getSystemService(DevicePolicyManager::class.java)?.let {
                it.isDeviceOwnerApp(context.packageName) || it.isProfileOwnerApp(context.packageName)
            }
        }
        val restrictionClear = readFlag {
            if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(UserManager::class.java)?.let {
                    !it.hasUserRestriction(UserManager.DISALLOW_CHANGE_WIFI_STATE)
                }
            } else true // This specific Android 13 restriction does not exist on Android 10.
        }
        val state = if (hardware == AuditFlag.YES && readPermission == AuditFlag.YES) readState {
            when (context.getSystemService(WifiManager::class.java)?.wifiState) {
                WifiManager.WIFI_STATE_ENABLED -> true
                WifiManager.WIFI_STATE_DISABLED -> false
                else -> null // transitional/unavailable state is not OFF
            }
        } else AuditState.UNKNOWN
        return WifiAudit(hardware, readPermission, changePermission, systemApp, owner, restrictionClear, state)
    }

    fun mobile(): MobileAudit {
        val feature = readFlag {
            context.packageManager.hasSystemFeature(
                if (Build.VERSION.SDK_INT >= 33) PackageManager.FEATURE_TELEPHONY_DATA
                else PackageManager.FEATURE_TELEPHONY,
            )
        }
        val modifyPermission = permission(Manifest.permission.MODIFY_PHONE_STATE)
        if (feature != AuditFlag.YES) return MobileAudit(hardware = feature, modifyPermission = modifyPermission)
        val telephony = context.getSystemService(TelephonyManager::class.java)
            ?: return MobileAudit(hardware = AuditFlag.UNKNOWN, modifyPermission = modifyPermission)
        val hardware = if (Build.VERSION.SDK_INT >= 31) readFlag { telephony.isDataCapable } else feature
        if (hardware != AuditFlag.YES) return MobileAudit(hardware = hardware, modifyPermission = modifyPermission)
        var defaultId: Int? = null
        val defaultAvailable = readFlag {
            val id = SubscriptionManager.getDefaultDataSubscriptionId()
            if (id < 0 || id == SubscriptionManager.DEFAULT_SUBSCRIPTION_ID) null
            else {
                defaultId = id
                true
            }
        }
        val id = defaultId ?: return MobileAudit(
            hardware = hardware, activeSubscription = defaultAvailable, modifyPermission = modifyPermission,
        )
        val perSubscription = try {
            telephony.createForSubscriptionId(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            return MobileAudit(hardware = hardware, modifyPermission = modifyPermission,
                activeSubscription = AuditFlag.DENIED, carrierPrivilege = AuditFlag.DENIED, state = AuditState.DENIED)
        } catch (_: RuntimeException) {
            null
        } ?: return MobileAudit(hardware = hardware, modifyPermission = modifyPermission)
        val carrier = readFlag { perSubscription.hasCarrierPrivileges() }
        val active = readFlag {
            val subscriptions = context.getSystemService(SubscriptionManager::class.java)
            when {
                permission(Manifest.permission.READ_PHONE_STATE) == AuditFlag.YES ->
                    subscriptions?.isActiveSubscriptionId(id)
                // getActiveSubscriptionInfo permits existing subscription-specific carrier privilege.
                // Use only existence; retain/log no SubscriptionInfo fields or identifiers.
                carrier == AuditFlag.YES -> subscriptions?.let { it.getActiveSubscriptionInfo(id) != null }
                else -> null
            }
        }
        val state = readState { perSubscription.isDataEnabled }
        // Default data subscription may change while the one-shot observations are being collected.
        // Discard the complete candidate rather than associate mixed observations with a new default.
        val stableDefault = readFlag { SubscriptionManager.getDefaultDataSubscriptionId() == id }
        return MobileAudit(
            hardware = hardware,
            activeSubscription = if (stableDefault == AuditFlag.YES) active else AuditFlag.UNKNOWN,
            defaultSubscriptionStable = stableDefault,
            modifyPermission = modifyPermission,
            carrierPrivilege = if (stableDefault == AuditFlag.YES) carrier else AuditFlag.UNKNOWN,
            state = if (stableDefault == AuditFlag.YES) state else AuditState.UNKNOWN,
        )
    }

    fun airplane(): AuditState = readState {
        when (Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, -1)) {
            0 -> false
            1 -> true
            else -> null
        }
    }
}

/** Uses the existing process IO scope supplied by AppModule; no new thread, listener or polling. */
@Singleton
internal class AndroidNetworkCapabilityAudit @Inject constructor(
    @ApplicationContext context: Context,
    scope: CoroutineScope,
    log: AppLog,
) {
    private val reader = AndroidNetworkCapabilityReader(context)
    private val runner = NetworkCapabilityAuditRunner(scope, reader::wifi, reader::mobile, reader::airplane, log::writeProbe)

    fun start() = runner.start()
}
