import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.system.Os;

/**
 * Device probe: can a root adb shell drop to the system uid (1000) and use the Bluetooth
 * service? Run on the screen:
 *   app_process -cp /data/local/tmp/btprobe.dex / BtProbe [connect|disconnect]
 * Without arguments it only reads. With "connect" or "disconnect" it connects or disconnects
 * Screenmate's preferred audio source (the phone).
 */
public class BtProbe {
    public static void main(String[] args) throws Exception {
        android.os.Looper.prepareMainLooper(); // BluetoothAdapter's Handler needs one
        System.out.println("start uid=" + Os.getuid());
        Os.setgid(1000);
        Os.setuid(1000);
        System.out.println("now uid=" + Os.getuid() + " gid=" + Os.getgid());

        // app_process never runs the framework's per-process init, so register the
        // Bluetooth service manager by hand (what SystemServiceRegistry does in apps).
        Class<?> bsm = Class.forName("android.os.BluetoothServiceManager");
        Class.forName("android.bluetooth.BluetoothFrameworkInitializer")
                .getMethod("setBluetoothServiceManager", bsm)
                .invoke(null, bsm.getConstructor().newInstance());
        System.out.println("service manager registered");

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        System.out.println("adapter=" + adapter);
        System.out.println("adapter enabled=" + adapter.isEnabled());
        Object preferred = BluetoothAdapter.class.getMethod("getPreferredAudioSource").invoke(adapter);
        System.out.println("preferred audio source=" + preferred);
        for (BluetoothDevice d : adapter.getBondedDevices()) {
            Object connected = BluetoothDevice.class.getMethod("isConnected").invoke(d);
            System.out.println("bonded " + d.getAddress() + " '" + d.getName() + "' connected=" + connected);
        }
        if (args.length > 0 && args[0].equals("connect") && preferred instanceof BluetoothDevice) {
            Object rc = BluetoothDevice.class.getMethod("connect").invoke(preferred);
            System.out.println("connect " + ((BluetoothDevice) preferred).getAddress() + " -> " + rc);
        }
        if (args.length > 0 && args[0].equals("disconnect") && preferred instanceof BluetoothDevice) {
            // Same call Settings uses; returns a BluetoothStatusCodes value (0 = SUCCESS).
            Object rc = BluetoothDevice.class.getMethod("disconnect").invoke(preferred);
            System.out.println("disconnect " + ((BluetoothDevice) preferred).getAddress() + " -> " + rc);
        }
    }
}
