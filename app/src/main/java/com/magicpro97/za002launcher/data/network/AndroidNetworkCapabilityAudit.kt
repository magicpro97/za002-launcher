package com.magicpro97.za002launcher.data.network

import android.Manifest
import android.annotation.SuppressLint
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
import java.util.concurrent.atomic.AtomicBoolean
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
        val state = if (hardware == AuditFlag.YES && readPermission == AuditFlag.YES) {
            // Keep the platform call and documented permission failure in the same lexical
            // try/catch: Android lint cannot see through a generic higher-order read wrapper.
            try {
                if (context.checkSelfPermission(Manifest.permission.ACCESS_WIFI_STATE) !=
                    PackageManager.PERMISSION_GRANTED) AuditState.DENIED
                else when (context.getSystemService(WifiManager::class.java)?.wifiState) {
                    WifiManager.WIFI_STATE_ENABLED -> AuditState.ON
                    WifiManager.WIFI_STATE_DISABLED -> AuditState.OFF
                    else -> AuditState.UNKNOWN
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                AuditState.DENIED
            } catch (_: RuntimeException) {
                AuditState.UNKNOWN
            }
        } else AuditState.UNKNOWN
        return WifiAudit(hardware, readPermission, changePermission, systemApp, owner, restrictionClear, state)
    }

    fun mobile(expectedDefaultId: Int? = null): MobileAudit {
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
        if (expectedDefaultId != null && id != expectedDefaultId) {
            return MobileAudit(hardware = hardware, modifyPermission = modifyPermission,
                defaultSubscriptionStable = AuditFlag.NO)
        }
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
        val carrier = try {
            if (perSubscription.hasCarrierPrivileges()) AuditFlag.YES else AuditFlag.NO
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            AuditFlag.DENIED
        } catch (_: RuntimeException) {
            AuditFlag.UNKNOWN
        }
        val phoneRead = permission(Manifest.permission.READ_PHONE_STATE)
        val active = activeSubscription(id, perSubscription)
        val mayReadData = permission(Manifest.permission.ACCESS_NETWORK_STATE) == AuditFlag.YES ||
            phoneRead == AuditFlag.YES || modifyPermission == AuditFlag.YES ||
            (Build.VERSION.SDK_INT >= 33 &&
                permission(Manifest.permission.READ_BASIC_PHONE_STATE) == AuditFlag.YES) ||
            carrier == AuditFlag.YES
        val state = if (mayReadData) {
            try {
                if (perSubscription.isDataEnabled) AuditState.ON else AuditState.OFF
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                AuditState.DENIED
            } catch (_: RuntimeException) {
                AuditState.UNKNOWN
            }
        } else AuditState.UNKNOWN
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

    /**
     * Public getActiveSubscriptionInfo supports READ_PHONE_STATE OR existing carrier privilege
     * on the exact subscription. Lint's manifest-only permission model cannot express the
     * carrier alternative; intentionally no dangerous phone permission declaration/prompt.
     * https://developer.android.com/reference/android/telephony/SubscriptionManager#getActiveSubscriptionInfo(int)
     */
    @SuppressLint("MissingPermission")
    private fun activeSubscription(id: Int, perSubscription: TelephonyManager): AuditFlag = try {
        val subscriptions = context.getSystemService(SubscriptionManager::class.java)
        when {
            subscriptions == null -> AuditFlag.UNKNOWN
            context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED || perSubscription.hasCarrierPrivileges() -> {
                // Only existence; never retain or log the SubscriptionInfo or ID.
                if (subscriptions.getActiveSubscriptionInfo(id) != null) AuditFlag.YES else AuditFlag.NO
            }
            else -> AuditFlag.UNKNOWN
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SecurityException) {
        AuditFlag.DENIED
    } catch (_: RuntimeException) {
        AuditFlag.UNKNOWN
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
    private val scope: CoroutineScope,
    private val log: AppLog,
) {
    private val reader = AndroidNetworkCapabilityReader(context)
    private val started = AtomicBoolean(false)

    // Build metadata is supplied by the application composition root, not a data-to-root import.
    fun start(versionCode: Int, versionName: String,
        emit: (NetworkCapabilityObservation, String) -> Unit = { _, raw -> log.writeProbe(raw) },
    ) {
        if (!started.compareAndSet(false, true)) return
        NetworkCapabilityAuditRunner(scope, reader::wifi, { reader.mobile() }, reader::airplane) {
            emit(it, "${it.logLine()} versionCode=$versionCode versionName=$versionName")
        }.start()
    }
}
