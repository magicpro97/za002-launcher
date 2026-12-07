package android.carsource;

/**
 * The vendor MCU battery interface, copied from the unit's firmware name only. The service is
 * system-owned: a normal app cannot call it (SecurityException), and there is no public service
 * action to bind. Kept so the launcher makes a real, guarded attempt instead of guessing a number.
 */
interface IMcuManager {
    int getBattery();
}
