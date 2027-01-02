package com.magicpro97.za002launcher.thermal

/** Nonthermal demand policy only. It neither qualifies thermal evidence nor
 * admits provider work, changes consent, or spends a daily/batch stamp. */
internal data class ThermalDemandEligibility(
    val consent: Boolean,
    val parked: Boolean,
    val freshMemory: Boolean,
    val network: Boolean,
    val ownedGrant: Boolean,
    val disk: Boolean,
    val essentialClear: Boolean,
    val due: Boolean,
    val activeWork: Boolean = false,
    val ready: Boolean = false,
    val localReadback: Boolean = false,
) {
    val wanted: Boolean get() = consent && parked && freshMemory && essentialClear &&
        (due || activeWork || ready) &&
        (localReadback || network && ownedGrant && disk)
}
