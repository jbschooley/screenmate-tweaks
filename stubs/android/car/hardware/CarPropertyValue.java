package android.car.hardware;

/**
 * Compile-only stub of a car framework class, matching Screenmate 1.1.1's android.car-module.jar.
 * build.sh compiles against it with -implicit:none, so it never ends up in the APK; at runtime
 * the real class (boot class path) is used.
 */
public class CarPropertyValue<T> {
    public int getPropertyId() { throw new RuntimeException("stub"); }

    public int getPropertyStatus() { throw new RuntimeException("stub"); }

    public T getValue() { throw new RuntimeException("stub"); }
}
