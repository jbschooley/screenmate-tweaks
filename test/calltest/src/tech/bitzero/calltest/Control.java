package tech.bitzero.calltest;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.util.Log;

/**
 * am broadcast --user 10 -n tech.bitzero.calltest/.Control -a register|ring|hangup [--es number 5550123]
 * register: registers the phone account (then enable it with `telecom set-phone-account-enabled`).
 * ring: a fake incoming call. hangup: the far end hangs up the last call.
 */
public class Control extends BroadcastReceiver {
    static PhoneAccountHandle handle(Context c) {
        return new PhoneAccountHandle(new ComponentName(c, FakeConnectionService.class), "fake");
    }

    @Override public void onReceive(Context c, Intent i) {
        TelecomManager tm = c.getSystemService(TelecomManager.class);
        String a = i.getAction();
        try {
            if ("register".equals(a)) {
                tm.registerPhoneAccount(PhoneAccount.builder(handle(c), "Call test")
                        .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
                        .addSupportedUriScheme(PhoneAccount.SCHEME_TEL).build());
            } else if ("ring".equals(a)) {
                String n = i.getStringExtra("number");
                Bundle b = new Bundle();
                b.putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, Uri.fromParts("tel", n != null ? n : "5550100", null));
                tm.addNewIncomingCall(handle(c), b);
            } else if ("hangup".equals(a) && FakeConnectionService.last != null) {
                FakeConnectionService.last.setDisconnected(new DisconnectCause(DisconnectCause.REMOTE));
                FakeConnectionService.last.destroy();
                FakeConnectionService.last = null;
            }
            Log.i("calltest", a + " ok");
            setResultData(a + " ok");
        } catch (Exception e) {
            Log.w("calltest", a + " failed", e);
            setResultData(a + " failed: " + e);
        }
    }
}
