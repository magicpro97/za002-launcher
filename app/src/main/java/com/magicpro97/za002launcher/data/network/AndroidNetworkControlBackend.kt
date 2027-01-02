package com.magicpro97.za002launcher.data.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.annotation.RequiresApi
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Candidate SDK adapter; caller must execute off main and supply a live real-park/lifecycle
 * predicate, not the display state or a captured Boolean. No privilege acquisition or probe
 * writes. A true result means the request returned normally, NOT that state changed.
 *
 * Foreground-scoped event bindings require successful registration before exposing controls.
 */
internal class AndroidNetworkControlBackend(
    context: Context,
    private val allowRealWrites: Boolean,
    private val onAvailability: (Any, NetworkObserverEvidence, () -> Boolean) -> Unit = { _, _, _ -> },
) {
    private val appContext = context.applicationContext
    private val reader = AndroidNetworkCapabilityReader(appContext)

    private data class MobileBinding(val id: Int, val identity: NetworkBindingIdentity)
    private class Binding(val owner: Any) {
        val wifiIdentity = NetworkBindingIdentity()
        @Volatile var wifiObserved = false
        val diagnostics = ObserverSnapshotLane(owner)
        @Volatile var mobile: MobileBinding? = null
    }
    private val binding = AtomicReference<Binding?>()
    private val eventLock = Mutex()

    private fun report(active: Binding, snapshot: ObserverSnapshot = active.diagnostics.current) {
        fun current() = binding.get() === active && active.diagnostics.isCurrent(snapshot)
        if (!current()) return
        val wifi = snapshot.wifi
        val mobile = snapshot.mobile
        try { onAvailability(active.owner, NetworkObserverEvidence(wifi.reason, wifi.flag, wifi.observer,
            mobile.reason, mobile.flag, mobile.observer), ::current) }
        catch (_: RuntimeException) { /* Optional diagnostics. */ }
    }

    @Suppress("DEPRECATION")
    fun events(owner: Any): Flow<Unit> = callbackFlow {
        eventLock.withLock {
            val active = Binding(owner)
            binding.set(active)
            val rebind = Channel<Unit>(Channel.CONFLATED)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) { trySend(Unit) }
            }
            var registeredWifi = false
            var subscriptions: SubscriptionManager? = null
            var listener: SubscriptionManager.OnSubscriptionsChangedListener? = null
            var registeredSubscriptions = false
            var mobileBinder: Job? = null
            try {
                val wifi = readWifi()
                ensureActive()
                if (wifi.hardware == AuditFlag.YES && wifi.existingRole == AuditFlag.YES &&
                    wifi.readPermission == AuditFlag.YES && wifi.changePermission == AuditFlag.YES) {
                    registeredWifi = try {
                        ContextCompat.registerReceiver(appContext, receiver,
                            IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION), ContextCompat.RECEIVER_EXPORTED)
                        true
                    } catch (_: SecurityException) { false }
                    catch (_: RuntimeException) { false }
                    active.wifiObserved = registeredWifi
                }
                active.diagnostics.replaceWifi(wifi.radioEvidence(when {
                    registeredWifi -> ObserverEvidence.REGISTERED
                    wifi.hardware == AuditFlag.YES && wifi.existingRole == AuditFlag.YES &&
                        wifi.readPermission == AuditFlag.YES && wifi.changePermission == AuditFlag.YES -> ObserverEvidence.UNAVAILABLE
                    else -> ObserverEvidence.NOT_ATTEMPTED
                }))
                ensureActive()
                val mobile = readMobile()
                ensureActive()
                // Register only when an authorized subscription is plausible. Otherwise resume
                // refresh provides discovery without a competing always-on telephony monitor.
                if (mobile.hardware == AuditFlag.YES && mobile.existingAuthorization == AuditFlag.YES) {
                    subscriptions = appContext.getSystemService(SubscriptionManager::class.java)
                    val callback = withContext(Dispatchers.Main.immediate) {
                        object : SubscriptionManager.OnSubscriptionsChangedListener() {
                            override fun onSubscriptionsChanged() { rebind.trySend(Unit) }
                        }
                    }
                    listener = callback
                    registeredSubscriptions = try {
                        val current = subscriptions
                        if (current == null) false else {
                            if (Build.VERSION.SDK_INT >= 30) {
                                current.addOnSubscriptionsChangedListener(appContext.mainExecutor, callback)
                            } else current.addOnSubscriptionsChangedListener(callback)
                            true
                        }
                    } catch (_: SecurityException) { false }
                    catch (_: RuntimeException) { false }
                }
                active.diagnostics.replaceMobile(null, mobile.radioEvidence(
                    if (!registeredSubscriptions && mobile.hardware == AuditFlag.YES &&
                        mobile.existingAuthorization == AuditFlag.YES) ObserverEvidence.UNAVAILABLE
                    else ObserverEvidence.NOT_ATTEMPTED))
                if (!registeredWifi && !registeredSubscriptions) {
                    report(active)
                    close()
                    return@withLock
                }
                if (registeredSubscriptions) mobileBinder = launch {
                    var manager: TelephonyManager? = null
                    var mobileListener: PhoneStateListener? = null
                    try {
                        for (ignored in rebind) {
                            val id = currentDefaultId()
                            if (id != null && id == active.mobile?.id) { trySend(Unit); continue }
                            active.diagnostics.replaceMobile(null, RadioEvidence(AvailabilityReason.SUBSCRIPTION,
                                AuditFlag.UNKNOWN, ObserverEvidence.STALE_BINDING))
                            active.mobile = null
                            mobileListener?.let { old -> unregisterMobileListener(manager, old) }
                            manager = null
                            mobileListener = null
                            val observation = id?.let { readMobile(it) }
                            var evidence = observation?.radioEvidence(ObserverEvidence.NOT_ATTEMPTED)
                                ?: RadioEvidence(AvailabilityReason.SUBSCRIPTION, AuditFlag.UNKNOWN, ObserverEvidence.NOT_ATTEMPTED)
                            if (registeredSubscriptions && id != null && observation?.candidate == true) {
                                evidence = evidence.copy(observer = ObserverEvidence.UNAVAILABLE)
                                ensureActive()
                                try {
                                    val current = appContext.getSystemService(TelephonyManager::class.java)
                                        ?.createForSubscriptionId(id)
                                    if (current != null) {
                                        val callback = object : PhoneStateListener(appContext.mainExecutor) {
                                            override fun onUserMobileDataStateChanged(enabled: Boolean) { trySend(Unit) }
                                        }
                                        ensureActive()
                                        current.listen(callback, PhoneStateListener.LISTEN_USER_MOBILE_DATA_STATE)
                                        manager = current
                                        mobileListener = callback
                                        active.mobile = MobileBinding(id, NetworkBindingIdentity())
                                        // Successful registration is not proof the default is still this subscription.
                                        evidence = evidence.copy(observer = ObserverEvidence.REGISTRATION_ATTEMPTED)
                                    }
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: SecurityException) { /* No subscription-specific access. */ }
                                catch (_: RuntimeException) { /* No observable mobile state, fail closed. */ }
                            }
                            val published = active.diagnostics.replaceMobile(active.mobile?.identity, evidence)
                            // An unbound attempt may be reported from the event owner; bound radio state
                            // must wait for the existing observe() default stability check.
                            if (active.mobile == null) report(active, published)
                            trySend(Unit)
                        }
                    } finally {
                        active.mobile = null
                        mobileListener?.let { old -> unregisterMobileListener(manager, old) }
                    }
                }
                if (!registeredSubscriptions) report(active)
                rebind.trySend(Unit)
                trySend(Unit)
                awaitClose { rebind.close() }
            } finally {
                binding.compareAndSet(active, null)
                rebind.close()
                if (registeredWifi) runCatching { appContext.unregisterReceiver(receiver) }
                if (registeredSubscriptions) listener?.let { callback ->
                    try { subscriptions?.removeOnSubscriptionsChangedListener(callback) }
                    catch (_: SecurityException) { /* Grant revoked during foreground teardown. */ }
                    catch (_: RuntimeException) { /* Service no longer available. */ }
                }
                withContext(NonCancellable) { mobileBinder?.cancelAndJoin() }
            }
        }
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.IO)

    @Suppress("DEPRECATION")
    private fun unregisterMobileListener(manager: TelephonyManager?, listener: PhoneStateListener) {
        // Unregister even if permission was revoked, without requesting/assuming an old grant.
        try { manager?.listen(listener, PhoneStateListener.LISTEN_NONE) }
        catch (_: SecurityException) { /* Access already revoked. */ }
        catch (_: RuntimeException) { /* Service no longer available. */ }
    }

    private fun currentDefaultId(): Int? = try {
        SubscriptionManager.getDefaultDataSubscriptionId().takeIf {
            it >= 0 && it != SubscriptionManager.DEFAULT_SUBSCRIPTION_ID
        }
    } catch (_: RuntimeException) { null }

    private fun readWifi(): WifiAudit = try { reader.wifi() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: SecurityException) { WifiAudit(state = AuditState.DENIED) }
        catch (_: RuntimeException) { WifiAudit() }

    private fun readMobile(expectedId: Int? = null): MobileAudit = try { reader.mobile(expectedId) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: SecurityException) { MobileAudit(state = AuditState.DENIED) }
        catch (_: RuntimeException) { MobileAudit() }

    fun observe(owner: Any): NetworkCommandState {
        val active = binding.get()?.takeIf { it.diagnostics.belongsTo(owner) } ?: return NetworkCommandState()
        val before = active.diagnostics.current
        val wifi = if (active.wifiObserved) readWifi() else WifiAudit()
        val mobileBinding = active.mobile
        val mobile = if (mobileBinding != null && mobileBinding.id == currentDefaultId()) readMobile(mobileBinding.id) else MobileAudit()
        if (binding.get() !== active) return NetworkCommandState()
        val mobileStable = mobileBinding != null && active.mobile === mobileBinding &&
            mobileBinding.id == currentDefaultId()
        val wifiEvidence = if (active.wifiObserved) wifi.radioEvidence(ObserverEvidence.REGISTERED) else before.wifi
        val mobileEvidence = when {
            mobileStable -> mobile.radioEvidence(ObserverEvidence.REGISTERED)
            mobileBinding != null -> RadioEvidence(AvailabilityReason.SUBSCRIPTION, AuditFlag.UNKNOWN, ObserverEvidence.STALE_BINDING)
            else -> before.mobile
        }
        active.diagnostics.observe(before, mobileBinding?.identity, wifiEvidence, mobileEvidence)?.let { report(active, it) }
        return NetworkCommandState(
            wifi = if (active.wifiObserved && wifi.candidate) wifi.state else AuditState.UNKNOWN,
            mobile = if (mobileStable && mobile.candidate) mobile.state else AuditState.UNKNOWN,
            wifiIdentity = active.wifiIdentity.takeIf { active.wifiObserved },
            mobileIdentity = mobileBinding?.identity.takeIf { mobileStable },
        )
    }

    @Suppress("DEPRECATION")
    fun request(command: PendingNetworkCommand, authorizedNow: () -> Boolean): Boolean {
        val active = binding.get() ?: return false
        if (!allowRealWrites || !authorizedNow()) return false
        val enabled = when (command.target) {
            AuditState.ON -> true
            AuditState.OFF -> false
            else -> return false
        }
        return try {
            when (command.id) {
                NetworkControlId.WIFI -> {
                    val current = reader.wifi()
                    if (active.wifiIdentity !== command.identity || !active.wifiObserved || !current.candidate || current.state == command.target) return false
                    val manager = appContext.getSystemService(WifiManager::class.java) ?: return false
                    if (binding.get() !== active || active.wifiIdentity !== command.identity || !authorizedNow()) return false
                    manager.setWifiEnabled(enabled)
                }
                NetworkControlId.MOBILE -> {
                    val mobileBinding = active.mobile ?: return false
                    if (mobileBinding.identity !== command.identity) return false
                    val id = mobileBinding.id
                    if (currentDefaultId() != id) return false
                    val current = reader.mobile(id)
                    if (!current.candidate || current.state == command.target) return false
                    val manager = appContext.getSystemService(TelephonyManager::class.java)
                        ?.createForSubscriptionId(id) ?: return false
                    val stillAuthorized = {
                        binding.get() === active && active.mobile === mobileBinding &&
                            mobileBinding.identity === command.identity && currentDefaultId() == id && authorizedNow()
                    }
                    if (Build.VERSION.SDK_INT >= 31) setUserData31(manager, enabled, stillAuthorized)
                    else setUserData29(manager, enabled, stillAuthorized)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun currentMobileWriteAccess(manager: TelephonyManager): Boolean =
        appContext.checkSelfPermission(Manifest.permission.MODIFY_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED || manager.hasCarrierPrivileges()

    /**
     * API31 USER reason permits existing MODIFY_PHONE_STATE OR carrier privilege on this
     * subscription. Manifest-only lint cannot represent that alternate SDK authorization.
     * No new grant is declared or acquired. Check it again before the final live guard.
     * https://developer.android.com/reference/android/telephony/TelephonyManager#setDataEnabledForReason(int,boolean)
     */
    @RequiresApi(31)
    @SuppressLint("MissingPermission")
    private fun setUserData31(manager: TelephonyManager, enabled: Boolean, authorizedNow: () -> Boolean): Boolean {
        return try {
            if (!currentMobileWriteAccess(manager) || !authorizedNow()) return false
            manager.setDataEnabledForReason(TelephonyManager.DATA_ENABLED_REASON_USER, enabled)
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: SecurityException) { false }
        catch (_: RuntimeException) { false }
    }

    /**
     * API29/30 public user-setting API has the same existing-grant/carrier alternative.
     * Static manifest lint cannot model carrier privilege. Guard and catch at this sole call.
     * https://developer.android.com/reference/android/telephony/TelephonyManager#setDataEnabled(boolean)
     */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun setUserData29(manager: TelephonyManager, enabled: Boolean, authorizedNow: () -> Boolean): Boolean {
        return try {
            if (!currentMobileWriteAccess(manager) || !authorizedNow()) return false
            manager.setDataEnabled(enabled)
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: SecurityException) { false }
        catch (_: RuntimeException) { false }
    }

}
