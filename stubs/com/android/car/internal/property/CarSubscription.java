package com.android.car.internal.property;

/**
 * Compile-only stub of a car framework class, matching Screenmate 1.1.1's android.car-module.jar.
 * build.sh compiles against it with -implicit:none, so it never ends up in the APK; at runtime
 * the real class (boot class path) is used.
 */
public class CarSubscription {
    public int[] areaIds;
    public int propertyId;
    public float updateRateHz;
}
