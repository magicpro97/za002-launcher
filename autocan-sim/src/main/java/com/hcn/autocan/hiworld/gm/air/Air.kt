// copied from app/src/main/java/com/hcn/autocan/hiworld/gm/air/Air.kt, sync by AirWireTest
package com.hcn.autocan.hiworld.gm.air

import android.os.Parcel
import android.os.Parcelable

/**
 * The vendor's climate payload, `com.hcn.autocan.hiworld.gm.air.AIR` from AutoCan.apk, read-only
 * on this app's side.
 *
 * The slot order in [AirWire] is a field-for-field copy of `AIR.writeToParcel` in the unit's APK
 * (smali_classes14/com/hcn/autocan/hiworld/gm/air/AIR.smali). Field names are kept in the comments
 * so the order can be diffed against that smali. Only the values the home draws are modelled; the
 * other slots are read and dropped, which keeps the stream aligned for the ones after them.
 *
 * The vendor's own `readFromParcel` also reads `airDualZoneFlag` and `rightWindSpeed`, which its
 * writer never writes - see docs/vehicle-signals.md. The wire is defined by the writer, so this
 * reader follows the writer and those two slots do not exist here.
 */
class AIR(
    val powerFlag: Int = 0,
    val windLevel: Int = 0,
    val windMode: Int = 0,
    val leftTempNum: String? = null,
    val rightTempNum: String? = null,
    val leftTempValue: Float = 0f,
    val rightTempValue: Float = 0f,
) : Parcelable {

    override fun writeToParcel(dest: Parcel, flags: Int) = AirWire.write(dest.asAirParcel(), this)

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<AIR> = object : Parcelable.Creator<AIR> {
            override fun createFromParcel(source: Parcel): AIR = AirWire.read(source.asAirParcel())
            override fun newArray(size: Int): Array<AIR?> = arrayOfNulls(size)
        }
    }
}

/**
 * The slice of `android.os.Parcel` the AIR wire format touches. An interface so a JVM unit test can
 * drive [AirWire] through a byte buffer - a real `Parcel` is a stub outside the device.
 */
internal interface AirParcel {
    fun writeString(value: String?)
    fun writeInt(value: Int)
    fun writeFloat(value: Float)
    fun writeIntArray(value: IntArray?)
    fun readString(): String?
    fun readInt(): Int
    fun readFloat(): Float
    fun readIntArray(): IntArray?
}

internal fun Parcel.asAirParcel(): AirParcel = object : AirParcel {
    override fun writeString(value: String?) = this@asAirParcel.writeString(value)
    override fun writeInt(value: Int) = this@asAirParcel.writeInt(value)
    override fun writeFloat(value: Float) = this@asAirParcel.writeFloat(value)
    override fun writeIntArray(value: IntArray?) = this@asAirParcel.writeIntArray(value)
    override fun readString(): String? = this@asAirParcel.readString()
    override fun readInt(): Int = this@asAirParcel.readInt()
    override fun readFloat(): Float = this@asAirParcel.readFloat()
    override fun readIntArray(): IntArray? = this@asAirParcel.createIntArray()
}

/** The AIR wire format, in the vendor's write order. */
internal object AirWire {

    fun read(p: AirParcel): AIR {
        p.readString()                                        // TAG
        val powerFlag = p.readInt()                             // powerFlag
        val windLevel = p.readInt()                             // wind_level
        val windMode = p.readInt()                              // windMode
        p.readInt()                                             // windMode_right
        p.readInt()                                             // bigAutoFlag
        p.readInt()                                             // smallAutoFlag
        p.readInt()                                             // acFlag
        p.readInt()                                             // lowFlag
        p.readInt()                                             // glassFrontFlag
        p.readInt()                                             // mirrorBackFlag
        p.readInt()                                             // hiFlag
        p.readInt()                                             // cycleMode
        p.readInt()                                             // windMax
        val leftTempNum = p.readString()                        // leftTempNum
        val rightTempNum = p.readString()                       // rightTempNum
        p.readInt()                                             // unit
        p.readString()                                          // str_unit
        p.readInt()                                             // dual
        p.readInt()                                             // flow
        p.readInt()                                             // mFrontDisFog
        p.readInt()                                             // mAutoMode
        p.readInt()                                             // rear
        p.readInt()                                             // mDisplay
        p.readInt()                                             // sync
        p.readInt()                                             // ACMax
        p.readIntArray()                                      // invisibleID
        p.readIntArray()                                      // visibleID
        p.readIntArray()                                      // invisibleID_REAR
        p.readIntArray()                                      // visibleID_REAR
        p.readInt()                                             // maxFront
        p.readInt()                                             // steerChairHeat
        p.readInt()                                             // leftChairWind
        p.readInt()                                             // rightChairWind
        p.readInt()                                             // mLeftWaist
        p.readInt()                                             // mRightWaist
        p.readInt()                                             // mLeftMassge
        p.readInt()                                             // mRightMassage
        p.readInt()                                             // autoLevel
        p.readInt()                                             // windIntensity
        p.readInt()                                             // econ
        p.readInt()                                             // ion
        p.readInt()                                             // innerCycle
        p.readInt()                                             // outerCycle
        p.readInt()                                             // zone
        p.readInt()                                             // winFrontHeatSp
        p.readInt()                                             // heat_steer
        p.readInt()                                             // mLock
        p.readInt()                                             // rear_lock
        p.readInt()                                             // info
        p.readInt()                                             // filter
        p.readInt()                                             // mNanoe
        p.readInt()                                             // mAutoSwing
        p.readInt()                                             // soft
        p.readInt()                                             // nomal
        p.readInt()                                             // fast
        p.readInt()                                             // follower
        p.readInt()                                             // rest
        p.readInt()                                             // temp
        p.readInt()                                             // aq
        p.readInt()                                             // ptc
        p.readInt()                                             // uvc
        p.readInt()                                             // beep
        p.readInt()                                             // heat
        p.readInt()                                             // manual
        p.readInt()                                             // autoDisfog
        p.readInt()                                             // comfort
        p.readInt()                                             // energyConsume
        p.readInt()                                             // chargeLevel
        p.readInt()                                             // cool
        val leftTempValue = p.readFloat()                       // leftTempValue
        val rightTempValue = p.readFloat()                      // rightTempValue
        p.readInt()                                             // leftTempLevel
        p.readInt()                                             // rightTempLevel
        p.readInt()                                             // aos
        p.readInt()                                             // airBag
        p.readInt()                                             // rearDisFog
        p.readInt()                                             // autoDisFog
        p.readInt()                                             // autoUpperVent
        p.readInt()                                             // leftChairHeat
        p.readInt()                                             // rightChairHeat
        p.readInt()                                             // windIce
        p.readInt()                                             // refrigeration
        p.readInt()                                             // frontSeatBlower
        p.readInt()                                             // manualStatus
        p.readInt()                                             // gCleanStatus
        p.readInt()                                             // rightAuto
        p.readInt()                                             // mono
        p.readInt()                                             // airWindModeType
        p.readInt()                                             // forest
        p.readInt()                                             // autoPostDefrost
        p.readInt()                                             // freshAir
        p.readInt()                                             // warmHands
        p.readInt()                                             // coolFeet
        p.readInt()                                             // warmFeet
        p.readInt()                                             // defogWindow
        p.readInt()                                             // rapidCooling
        p.readInt()                                             // warmMode
        p.readInt()                                             // coolMode
        p.readInt()                                             // smokeMode
        p.readInt()                                             // rainMode
        p.readInt()                                             // chairBackHeatLeft
        p.readInt()                                             // chairBackHeatRight
        return AIR(
            powerFlag = powerFlag,
            windLevel = windLevel,
            windMode = windMode,
            leftTempNum = leftTempNum,
            rightTempNum = rightTempNum,
            leftTempValue = leftTempValue,
            rightTempValue = rightTempValue,
        )
    }

    /** Only used by the round-trip test and by nothing at runtime: this app never sends AIR back. */
    fun write(p: AirParcel, a: AIR) {
        p.writeString(null)                                     // TAG
        p.writeInt(a.powerFlag)                                 // powerFlag
        p.writeInt(a.windLevel)                                 // wind_level
        p.writeInt(a.windMode)                                  // windMode
        p.writeInt(0)                                           // windMode_right
        p.writeInt(0)                                           // bigAutoFlag
        p.writeInt(0)                                           // smallAutoFlag
        p.writeInt(0)                                           // acFlag
        p.writeInt(0)                                           // lowFlag
        p.writeInt(0)                                           // glassFrontFlag
        p.writeInt(0)                                           // mirrorBackFlag
        p.writeInt(0)                                           // hiFlag
        p.writeInt(0)                                           // cycleMode
        p.writeInt(0)                                           // windMax
        p.writeString(a.leftTempNum)                            // leftTempNum
        p.writeString(a.rightTempNum)                           // rightTempNum
        p.writeInt(0)                                           // unit
        p.writeString(null)                                     // str_unit
        p.writeInt(0)                                           // dual
        p.writeInt(0)                                           // flow
        p.writeInt(0)                                           // mFrontDisFog
        p.writeInt(0)                                           // mAutoMode
        p.writeInt(0)                                           // rear
        p.writeInt(0)                                           // mDisplay
        p.writeInt(0)                                           // sync
        p.writeInt(0)                                           // ACMax
        p.writeIntArray(null)                                   // invisibleID
        p.writeIntArray(null)                                   // visibleID
        p.writeIntArray(null)                                   // invisibleID_REAR
        p.writeIntArray(null)                                   // visibleID_REAR
        p.writeInt(0)                                           // maxFront
        p.writeInt(0)                                           // steerChairHeat
        p.writeInt(0)                                           // leftChairWind
        p.writeInt(0)                                           // rightChairWind
        p.writeInt(0)                                           // mLeftWaist
        p.writeInt(0)                                           // mRightWaist
        p.writeInt(0)                                           // mLeftMassge
        p.writeInt(0)                                           // mRightMassage
        p.writeInt(0)                                           // autoLevel
        p.writeInt(0)                                           // windIntensity
        p.writeInt(0)                                           // econ
        p.writeInt(0)                                           // ion
        p.writeInt(0)                                           // innerCycle
        p.writeInt(0)                                           // outerCycle
        p.writeInt(0)                                           // zone
        p.writeInt(0)                                           // winFrontHeatSp
        p.writeInt(0)                                           // heat_steer
        p.writeInt(0)                                           // mLock
        p.writeInt(0)                                           // rear_lock
        p.writeInt(0)                                           // info
        p.writeInt(0)                                           // filter
        p.writeInt(0)                                           // mNanoe
        p.writeInt(0)                                           // mAutoSwing
        p.writeInt(0)                                           // soft
        p.writeInt(0)                                           // nomal
        p.writeInt(0)                                           // fast
        p.writeInt(0)                                           // follower
        p.writeInt(0)                                           // rest
        p.writeInt(0)                                           // temp
        p.writeInt(0)                                           // aq
        p.writeInt(0)                                           // ptc
        p.writeInt(0)                                           // uvc
        p.writeInt(0)                                           // beep
        p.writeInt(0)                                           // heat
        p.writeInt(0)                                           // manual
        p.writeInt(0)                                           // autoDisfog
        p.writeInt(0)                                           // comfort
        p.writeInt(0)                                           // energyConsume
        p.writeInt(0)                                           // chargeLevel
        p.writeInt(0)                                           // cool
        p.writeFloat(a.leftTempValue)                           // leftTempValue
        p.writeFloat(a.rightTempValue)                          // rightTempValue
        p.writeInt(0)                                           // leftTempLevel
        p.writeInt(0)                                           // rightTempLevel
        p.writeInt(0)                                           // aos
        p.writeInt(0)                                           // airBag
        p.writeInt(0)                                           // rearDisFog
        p.writeInt(0)                                           // autoDisFog
        p.writeInt(0)                                           // autoUpperVent
        p.writeInt(0)                                           // leftChairHeat
        p.writeInt(0)                                           // rightChairHeat
        p.writeInt(0)                                           // windIce
        p.writeInt(0)                                           // refrigeration
        p.writeInt(0)                                           // frontSeatBlower
        p.writeInt(0)                                           // manualStatus
        p.writeInt(0)                                           // gCleanStatus
        p.writeInt(0)                                           // rightAuto
        p.writeInt(0)                                           // mono
        p.writeInt(0)                                           // airWindModeType
        p.writeInt(0)                                           // forest
        p.writeInt(0)                                           // autoPostDefrost
        p.writeInt(0)                                           // freshAir
        p.writeInt(0)                                           // warmHands
        p.writeInt(0)                                           // coolFeet
        p.writeInt(0)                                           // warmFeet
        p.writeInt(0)                                           // defogWindow
        p.writeInt(0)                                           // rapidCooling
        p.writeInt(0)                                           // warmMode
        p.writeInt(0)                                           // coolMode
        p.writeInt(0)                                           // smokeMode
        p.writeInt(0)                                           // rainMode
        p.writeInt(0)                                           // chairBackHeatLeft
        p.writeInt(0)                                           // chairBackHeatRight
    }
}
