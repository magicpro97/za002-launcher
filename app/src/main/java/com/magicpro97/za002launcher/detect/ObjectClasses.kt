package com.magicpro97.za002launcher.detect

/**
 * The three classes the warning layer draws. COCO's 90 labels fold into these; everything else is
 * dropped, because the panel only ever needs to say "người / xe 2 bánh / xe 4 bánh".
 */
enum class ObjectClass(val displayName: String, val realHeightM: Float) {
    PEDESTRIAN("Người đi bộ", 1.7f),
    TWO_WHEEL("Xe 2 bánh", 1.5f),
    FOUR_WHEEL("Xe 4 bánh", 1.5f);

    companion object {
        /**
         * The model's own 0-based COCO list: person 0, bicycle 1, car 2, motorcycle 3, bus 5,
         * truck 7. Its bundled labelmap.txt starts with a "???" placeholder line that the tensor
         * ids do not use — measured on device, person comes back as 0.
         */
        internal val COCO_INDEX = mapOf(
            0 to PEDESTRIAN,
            1 to TWO_WHEEL,
            3 to TWO_WHEEL,
            2 to FOUR_WHEEL,
            5 to FOUR_WHEEL,
            7 to FOUR_WHEEL,
        )
    }
}

enum class WarnLevel { NONE, YELLOW, ORANGE, RED }
