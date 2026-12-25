package tech.bitzero.calltest;

import android.net.Uri;
import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.ConnectionService;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.util.Log;

/** Fake calls for testing: incoming ones ring until answered, outgoing ones are answered after 3 s. */
public class FakeConnectionService extends ConnectionService {
    static Connection last;

    static final class Fake extends Connection {
        Fake(Uri number) {
            setAddress(number, TelecomManager.PRESENTATION_ALLOWED);
            setCallerDisplayName("Test Caller", TelecomManager.PRESENTATION_ALLOWED);
            setConnectionCapabilities(CAPABILITY_HOLD | CAPABILITY_SUPPORT_HOLD | CAPABILITY_MUTE);
            setAudioModeIsVoip(false);
            last = this;
        }
        @Override public void onAnswer(int videoState) { Log.i("calltest", "answer"); setActive(); }
        @Override public void onReject() { Log.i("calltest", "reject"); end(DisconnectCause.REJECTED); }
        @Override public void onDisconnect() { Log.i("calltest", "disconnect"); end(DisconnectCause.LOCAL); }
        @Override public void onHold() { Log.i("calltest", "hold"); setOnHold(); }
        @Override public void onUnhold() { Log.i("calltest", "unhold"); setActive(); }
        @Override public void onPlayDtmfTone(char c) { Log.i("calltest", "dtmf " + c); }
        void end(int cause) { setDisconnected(new DisconnectCause(cause)); destroy(); }
    }

    @Override public Connection onCreateIncomingConnection(PhoneAccountHandle h, ConnectionRequest r) {
        Uri n = r.getExtras() == null ? null : r.getExtras().getParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, Uri.class);
        Fake c = new Fake(n != null ? n : Uri.fromParts("tel", "5550100", null));
        c.setRinging();
        return c;
    }

    @Override public Connection onCreateOutgoingConnection(PhoneAccountHandle h, ConnectionRequest r) {
        Fake c = new Fake(r.getAddress());
        c.setDialing();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(c::setActive, 3000);
        return c;
    }
}
