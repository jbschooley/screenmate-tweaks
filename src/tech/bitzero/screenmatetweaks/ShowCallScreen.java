package tech.bitzero.screenmatetweaks;

import android.app.Activity;
import android.os.Bundle;

/**
 * A request for the dialer's full call screen. The window keeper intercepts this launch and opens the
 * call screen itself (it may start the dialer's non-exported activity; this app may not). If the daemon
 * isn't running, the launch arrives here and does nothing.
 */
public class ShowCallScreen extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        finish();
    }
}
