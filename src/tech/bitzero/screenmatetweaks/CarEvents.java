package tech.bitzero.screenmatetweaks;

import android.car.ICar;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyEvent;
import android.car.hardware.property.ICarProperty;
import android.car.hardware.property.ICarPropertyEventListener;
import android.os.IBinder;
import com.android.car.internal.property.CarSubscription;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Car signals pushed by car_service, the way Screenmate's own apps get them, so LockWatch needn't start a
 * dumpsys every 2 s. Events arrive on a binder thread; LockWatch reads them from its loop.
 */
final class CarEvents extends ICarPropertyEventListener.Stub implements IBinder.DeathRecipient {
    /** Teslogic's vendor property for VCSEC_vehicleLockStatus: global, int32, same values as the CAN signal. */
    static final int LOCK = 0x214004bc;
    /**
     * VCFRONT_vehiclePowerState. Found by snapshotting every vendor property while the power state went 1, 2, 1
     * (opening and closing the door); this was the only one that followed it. Don't repeat that scan: reading
     * all 2,475 properties once crashed the Vehicle HAL, which took car_service, the launcher and System UI with it.
     */
    static final int POWER = 0x21400424;
    /*
     * The rest come from the name-to-ID table in Teslogic's Vehicle HAL library (lib64/
     * android.hardware.automotive.vehicle.impl-teslogic.so, .data.rel.ro: low 12 bits, name, CAN message),
     * read from the firmware file, not the car. That table also gives LOCK and POWER above, and Screenmate's
     * own app subscribes to ANY_DOOR and OCCUPANTS. Values: 0 or 1, OCCUPANTS a count.
     */
    static final int DRIVER_PRESENT = 0x2140039f; // VCFRONT_UP_driverPresent: seated with the door shut
    static final int DRIVER_DOOR = 0x214003a0;    // VCFRONT_UP_frontDriverDoorOpen
    static final int ANY_DOOR = 0x214003af;       // VCFRONT_anyDoorOpen
    static final int OCCUPANTS = 0x21400403;      // VCFRONT_occupantCount

    private final Map<Integer, String> values = new HashMap<>(); // guarded by this
    private long version;                                       // guarded by this; bumped on every change
    private boolean dead;                                       // guarded by this

    static CarEvents subscribe(int... props) throws Exception {
        IBinder car = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "car_service");
        if (car == null) throw new IllegalStateException("no car_service");
        IBinder b = ICar.Stub.asInterface(car).getCarService("property");
        ICarProperty prop = ICarProperty.Stub.asInterface(b);
        CarEvents e = new CarEvents();
        List<CarSubscription> subs = new ArrayList<>();
        for (int p : props) {
            try {
                e.set(p, prop.getProperty(p, 0));
            } catch (Exception notYet) {
                // The car may not have sent it yet; the subscription delivers it when it does.
                LockWatch.log(String.format("car_service: no value yet for 0x%08x (%s)", p, notYet));
            }
            CarSubscription s = new CarSubscription();
            s.propertyId = p;
            s.areaIds = new int[]{0};
            s.updateRateHz = 0f; // on change
            subs.add(s);
        }
        b.linkToDeath(e, 0);
        prop.registerListener(subs, e);
        return e;
    }

    @Override public void onEvent(List<CarPropertyEvent> events) {
        for (CarPropertyEvent ev : events) {
            CarPropertyValue<?> v = ev.getCarPropertyValue();
            if (ev.getEventType() == CarPropertyEvent.PROPERTY_EVENT_PROPERTY_CHANGE) set(v.getPropertyId(), v);
        }
    }

    private synchronized void set(int prop, CarPropertyValue<?> v) {
        values.put(prop, v == null || v.getPropertyStatus() != 0 || v.getValue() == null ? "?" : String.valueOf(v.getValue()));
        version++;
        notifyAll();
    }

    @Override public synchronized void binderDied() {
        dead = true;
        notifyAll();
    }

    synchronized String get(int prop) { return values.getOrDefault(prop, "?"); }

    synchronized long version() { return version; }

    synchronized boolean dead() { return dead; }

    /** Waits up to ms, returning early once anything has changed since version seen. */
    synchronized void await(long seen, long ms) throws InterruptedException {
        if (!dead && version == seen) wait(ms);
    }
}
