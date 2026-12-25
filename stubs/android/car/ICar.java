package android.car;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

/**
 * Compile-only stub of a car framework class, matching Screenmate 1.1.1's android.car-module.jar.
 * build.sh compiles against it with -implicit:none, so it never ends up in the APK; at runtime
 * the real class (boot class path) is used.
 */
public interface ICar extends IInterface {
    IBinder getCarService(String name) throws RemoteException;

    abstract class Stub extends Binder implements ICar {
        public static ICar asInterface(IBinder b) { throw new RuntimeException("stub"); }
    }
}
