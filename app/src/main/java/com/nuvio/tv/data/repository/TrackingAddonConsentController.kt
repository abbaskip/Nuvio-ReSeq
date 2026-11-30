package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.repository.AddonRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** Each prompt represents one decision, including repeated requests for the same installation. */
class PendingTrackingAddonInstall(
    val installUrl: String,
    val addon: Addon,
    val profileId: Int,
    val alreadyInstalled: Boolean
)

@Singleton
class TrackingAddonConsentController @Inject constructor(
    private val addonRepository: AddonRepository,
    private val permissions: TrackingAddonPermissions
) {
    private val _pending = MutableStateFlow<PendingTrackingAddonInstall?>(null)
    val pending: StateFlow<PendingTrackingAddonInstall?> = _pending.asStateFlow()
    private var decision: CompletableDeferred<Boolean>? = null

    @Synchronized
    fun request(installUrl: String, addon: Addon, alreadyInstalled: Boolean = false): Deferred<Boolean> {
        decision?.complete(false)
        val newDecision = CompletableDeferred<Boolean>()
        decision = newDecision
        _pending.value = PendingTrackingAddonInstall(installUrl, addon, permissions.activeProfile(), alreadyInstalled)
        return newDecision
    }

    @Synchronized
    fun dismiss(expected: PendingTrackingAddonInstall) {
        if (_pending.value !== expected) return
        _pending.value = null
        decision?.complete(false)
        decision = null
    }

    suspend fun install(pending: PendingTrackingAddonInstall): Addon? {
        val answer = synchronized(this) {
            if (_pending.value !== pending) return null
            _pending.value = null
            decision.also { decision = null }
        }
        try {
            if (permissions.activeProfile() != pending.profileId) return null
            if (pending.alreadyInstalled) {
                if (addonRepository.getInstalledAddons().first().none { it.baseUrl == pending.addon.baseUrl && it.id == pending.addon.id }) return null
            } else {
                addonRepository.addAddon(pending.installUrl)
            }
            if (permissions.activeProfile() != pending.profileId) return null
            permissions.grant(pending.profileId, pending.addon)
            answer?.complete(true)
            return pending.addon
        } finally {
            answer?.complete(false)
        }
    }
}
