package com.magicpro97.za002launcher.detect

/**
 * The four classes the warning layer draws, with the real height the depth formula uses (metres,
 * Vietnamese traffic). COCO's 90 labels fold into these; every other class is dropped, because the
 * panel only ever needs to say "người đi bộ / xe máy / ô tô con / ô tô tải".
 *
 * ponytail: fixed heights, not a per-model table - a truck that is really 4 m reads 25% too far.
 * Move [realHeightM] into Settings once the owner can tape-measure the trucks he sees daily.
 */
enum class ObjectClass(val displayName: String, val realHeightM: Float) {
    PEDESTRIAN("Người đi bộ", 1.7f),
    MOTORCYCLE("Xe máy", 1.5f),
    CAR("Ô tô con", 1.45f),
    TRUCK("Ô tô tải", 3.2f);

    companion object {
        /**
         * 0-based COCO 90-class indices emitted by `ssd-mobilenet-v1-300-int8.tflite`
         * (`TFLite_Detection_PostProcess`):
         * - 0: person -> [PEDESTRIAN]
         * - 1: bicycle -> [MOTORCYCLE] (cyclists / e-bikes on Vietnamese roads)
         * - 2: car -> [CAR]
         * - 3: motorcycle -> [MOTORCYCLE]
         * - 5: bus -> [TRUCK] (buses / minibuses / coaches)
         * - 7: truck -> [TRUCK]
         */
        internal val COCO_INDEX = mapOf(
            0 to PEDESTRIAN,
            1 to MOTORCYCLE,
            2 to CAR,
            3 to MOTORCYCLE,
            5 to TRUCK,
            7 to TRUCK,
        )
    }
}

enum class WarnLevel { NONE, YELLOW, ORANGE, RED }
