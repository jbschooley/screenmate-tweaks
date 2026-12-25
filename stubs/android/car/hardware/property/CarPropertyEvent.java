package android.car.hardware.property;

import android.car.hardware.CarPropertyValue;

/**
 * Compile-only stub of a car framework class, matching Screenmate 1.1.1's android.car-module.jar.
 * build.sh compiles against it with -implicit:none, so it never ends up in the APK; at runtime
 * the real class (boot class path) is used.
 */
public class CarPropertyEvent {
    public static final int PROPERTY_EVENT_PROPERTY_CHANGE = 0;

    public int getEventType() { throw new RuntimeException("stub"); }

    public CarPropertyValue<?> getCarPropertyValue() { throw new RuntimeException("stub"); }
}
