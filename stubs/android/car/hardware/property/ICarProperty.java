package android.car.hardware.property;

import android.car.hardware.CarPropertyValue;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;
import com.android.car.internal.property.CarSubscription;
import java.util.List;

/**
 * Compile-only stub of a car framework class, matching Screenmate 1.1.1's android.car-module.jar.
 * build.sh compiles against it with -implicit:none, so it never ends up in the APK; at runtime
 * the real class (boot class path) is used.
 */
public interface ICarProperty extends IInterface {
    void registerListener(List<CarSubscription> subscriptions, ICarPropertyEventListener listener) throws RemoteException;

    CarPropertyValue getProperty(int prop, int areaId) throws RemoteException;

    abstract class Stub extends Binder implements ICarProperty {
        public static ICarProperty asInterface(IBinder b) { throw new RuntimeException("stub"); }
    }
}
