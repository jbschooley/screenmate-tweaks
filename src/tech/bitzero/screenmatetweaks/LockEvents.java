package tech.bitzero.screenmatetweaks;

import android.car.ICar;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyEvent;
import android.car.hardware.property.ICarProperty;
import android.car.hardware.property.ICarPropertyEventListener;
import android.os.IBinder;
import com.android.car.internal.property.CarSubscription;
import java.util.List;
import java.util.Objects;

/**
 * The car's lock status pushed by car_service, the way Screenmate's own lock button gets it, so LockWatch
 * needn't start a dumpsys every 2 s. Events arrive on a binder thread; LockWatch reads them from its loop.
 */
final class LockEvents extends ICarPropertyEventListener.Stub implements IBinder.DeathRecipient {
    /** Teslogic's vendor property for VCSEC_vehicleLockStatus: global, int32, same values as the CAN signal. */
    static final int LOCK_PROP = 0x214004bc;

    private String lock = "?"; // guarded by this
    private boolean dead;      // guarded by this

    static LockEvents subscribe() throws Exception {
        IBinder car = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "car_service");
        if (car == null) throw new IllegalStateException("no car_service");
        IBinder b = ICar.Stub.asInterface(car).getCarService("property");
        ICarProperty prop = ICarProperty.Stub.asInterface(b);
        LockEvents e = new LockEvents();
        try {
            e.set(prop.getProperty(LOCK_PROP, 0));
        } catch (Exception notYet) {
            // The car may not have sent it yet; the subscription delivers it when it does.
            LockWatch.log("lock status: no value yet (" + notYet + ")");
        }
        CarSubscription s = new CarSubscription();
        s.propertyId = LOCK_PROP;
        s.areaIds = new int[]{0};
        s.updateRateHz = 0f; // on change
        b.linkToDeath(e, 0);
        prop.registerListener(List.of(s), e);
        return e;
    }

    @Override public void onEvent(List<CarPropertyEvent> events) {
        for (CarPropertyEvent ev : events) {
            CarPropertyValue<?> v = ev.getCarPropertyValue();
            if (ev.getEventType() == CarPropertyEvent.PROPERTY_EVENT_PROPERTY_CHANGE && v.getPropertyId() == LOCK_PROP) set(v);
        }
    }

    private synchronized void set(CarPropertyValue<?> v) {
        lock = v == null || v.getPropertyStatus() != 0 || v.getValue() == null ? "?" : String.valueOf(v.getValue());
        notifyAll();
    }

    @Override public synchronized void binderDied() {
        dead = true;
        notifyAll();
    }

    synchronized String lock() { return lock; }

    synchronized boolean dead() { return dead; }

    /** Waits up to ms, returning early once the lock status differs from seen. */
    synchronized void await(String seen, long ms) throws InterruptedException {
        if (!dead && Objects.equals(lock, seen)) wait(ms);
    }
}
