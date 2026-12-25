package android.car.hardware.property;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;
import java.util.List;

/**
 * Compile-only stub of a car framework class, matching Screenmate 1.1.1's android.car-module.jar.
 * build.sh compiles against it with -implicit:none, so it never ends up in the APK; at runtime
 * the real class (boot class path) is used.
 */
public interface ICarPropertyEventListener extends IInterface {
    void onEvent(List<CarPropertyEvent> events) throws RemoteException;

    abstract class Stub extends Binder implements ICarPropertyEventListener {
        public Stub() { }

        @Override public IBinder asBinder() { return this; }
    }
}
