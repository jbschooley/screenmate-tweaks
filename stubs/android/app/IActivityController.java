package android.app;

import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

/**
 * Compile-only stub of the hidden AIDL interface, matching Screenmate 1.1.1's framework.jar.
 * build.sh compiles against it with -implicit:none, so it never ends up in the APK; at runtime
 * the framework's own class (boot class path) is used.
 */
public interface IActivityController extends IInterface {
    boolean activityResuming(String pkg) throws RemoteException;

    boolean activityStarting(Intent intent, String pkg) throws RemoteException;

    boolean appCrashed(String processName, int pid, String shortMsg, String longMsg, long timeMillis,
            String stackTrace) throws RemoteException;

    int appEarlyNotResponding(String processName, int pid, String annotation) throws RemoteException;

    int appNotResponding(String processName, int pid, String processStats) throws RemoteException;

    int systemNotResponding(String msg) throws RemoteException;

    abstract class Stub extends Binder implements IActivityController {
        public Stub() { }

        @Override public IBinder asBinder() { return this; }
    }
}
