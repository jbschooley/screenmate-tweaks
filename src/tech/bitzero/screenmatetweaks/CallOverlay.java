package tech.bitzero.screenmatetweaks;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telecom.Call;
import android.telecom.InCallService;
import android.telecom.VideoProfile;
import android.telephony.PhoneNumberUtils;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows calls in a small draggable pill instead of the dialer's call screen.
 *
 * Telecom binds this as a non-UI InCallService because the app holds the MANAGE_ONGOING_CALLS app-op
 * (granted with root by Switcher.startWatch); the overlay window needs SYSTEM_ALERT_WINDOW, granted the
 * same way. The window keeper hides the stock call screen while this is on, except when the pill's
 * expand button asks for it (through ShowCallScreen).
 */
public class CallOverlay extends InCallService {
    private final List<Call> calls = new ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Call.Callback callback = new Call.Callback() {
        @Override public void onStateChanged(Call c, int state) { update(); }
        @Override public void onDetailsChanged(Call c, Call.Details d) { update(); }
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() { update(); }
    };
    private final Runnable hide = this::hide;

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private LinearLayout root, pill;
    private boolean atTop; // anchored to the top edge: the keypad opens below the pill, else above it
    private GridLayout keypad;
    private TextView name, status;
    private ImageButton answer, end, mute, keys, expand;
    private boolean muted;

    @Override public void onCallAdded(Call call) {
        calls.add(call);
        call.registerCallback(callback);
        Log.i("tweaks", "call overlay: call added, state " + call.getDetails().getState());
        ui.removeCallbacks(hide);
        try {
            show();
        } catch (RuntimeException e) { // no overlay permission: the stock screen is the fallback
            Log.w("tweaks", "call overlay: can't show", e);
        }
        update();
    }

    @Override public void onCallRemoved(Call call) {
        call.unregisterCallback(callback);
        calls.remove(call);
        if (calls.isEmpty() && root != null) {
            status.setText("Call ended");
            for (View v : new View[]{answer, end, mute, keys, expand, keypad}) setVisible(v, false);
            ui.removeCallbacks(tick);
            ui.postDelayed(hide, 1500);
        } else {
            update();
        }
    }

    @Override public void onMuteStateChanged(boolean isMuted) {
        muted = isMuted;
        update();
    }

    @Override public void onDestroy() {
        hide();
        super.onDestroy();
    }

    /** The call the pill is about: a ringing one first, then one being dialled, then the active one. */
    private Call primary() {
        int[] order = {Call.STATE_RINGING, Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_ACTIVE, Call.STATE_HOLDING};
        for (int s : order) for (Call c : calls) if (c.getDetails().getState() == s) return c;
        return calls.isEmpty() ? null : calls.get(0);
    }

    private void update() {
        ui.removeCallbacks(tick);
        Call c = primary();
        if (root == null || c == null) return;
        setVisible(end, true);
        setVisible(expand, true);
        Call.Details d = c.getDetails();
        name.setText(label(d));
        int state = d.getState();
        boolean ringing = state == Call.STATE_RINGING, active = state == Call.STATE_ACTIVE;
        status.setText(statusText(state, d.getConnectTimeMillis()));
        setVisible(answer, ringing);
        setVisible(mute, !ringing);
        setVisible(keys, active);
        if (!active) keypad.setVisibility(View.GONE);
        mute.setImageResource(muted ? R.drawable.ic_mic_off : R.drawable.ic_mic);
        mute.setBackground(circle(muted ? 0xFFFFFFFF : 0x33FFFFFF));
        mute.setColorFilter(muted ? 0xFF1E2A3A : 0xFFFFFFFF);
        if (active) ui.postDelayed(tick, 1000);
    }

    static String statusText(int state, long connectedAt) {
        switch (state) {
            case Call.STATE_RINGING: return "Incoming call";
            case Call.STATE_DIALING: case Call.STATE_CONNECTING: case Call.STATE_NEW: return "Calling…";
            case Call.STATE_HOLDING: return "On hold";
            case Call.STATE_DISCONNECTING: case Call.STATE_DISCONNECTED: return "Call ended";
            case Call.STATE_ACTIVE:
                return connectedAt > 0 ? DateUtils.formatElapsedTime((System.currentTimeMillis() - connectedAt) / 1000) : "Connected";
            default: return "";
        }
    }

    /** Contact name if Telecom matched one, else the network's caller name, else the formatted number. */
    private static String label(Call.Details d) {
        if (!TextUtils.isEmpty(d.getContactDisplayName())) return d.getContactDisplayName();
        if (!TextUtils.isEmpty(d.getCallerDisplayName())) return d.getCallerDisplayName();
        Uri h = d.getHandle();
        if (h == null || TextUtils.isEmpty(h.getSchemeSpecificPart())) return "Unknown";
        String f = PhoneNumberUtils.formatNumber(h.getSchemeSpecificPart(), "US");
        return f != null ? f : h.getSchemeSpecificPart();
    }

    // ---- the window

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    private static GradientDrawable rounded(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    /** Our panel colour at the Screenmate dashboard's transparency, worked out the way its DashboardView does. */
    private int panelColor() {
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        float t = Settings.Global.getFloat(getContentResolver(),
                dark ? "screenmate_dashboard_transparency_dark" : "screenmate_dashboard_transparency_light", dark ? 0.1f : 0f);
        t = Math.max(0f, Math.min(0.8f, t));
        if (dark && t > 0.1f) {
            float f = (t - 0.1f) / 0.7f;
            t = (f - 2 * f * f * (1 - f)) * 0.7f + 0.1f;
        }
        return Math.round(255 * (1 - t)) << 24 | 0x1E2A3A;
    }

    private ImageButton button(int icon, int color, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setBackground(circle(color));
        b.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(48), dp(48));
        p.setMarginStart(dp(8));
        b.setLayoutParams(p);
        return b;
    }

    private static void setVisible(View v, boolean on) {
        v.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void show() {
        if (root != null) return;
        wm = getSystemService(WindowManager.class);
        int panel = panelColor();

        pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(20), dp(8), dp(8), dp(8));
        pill.setBackground(rounded(panel, dp(32)));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setMinimumWidth(dp(140));
        name = new TextView(this);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(18);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setMaxWidth(dp(260));
        status = new TextView(this);
        status.setTextColor(0xFF9FB3C8);
        status.setTextSize(14);
        text.addView(name);
        text.addView(status);
        text.setOnTouchListener(new Drag());
        pill.addView(text);

        mute = button(R.drawable.ic_mic, 0x33FFFFFF, v -> setMuted(!muted));
        keys = button(R.drawable.ic_dialpad, 0x33FFFFFF, v -> showKeypad(keypad.getVisibility() != View.VISIBLE));
        expand = button(R.drawable.ic_open_full, 0x33FFFFFF, v -> {
            showKeypad(false);
            openCallScreen();
        });
        answer = button(R.drawable.ic_call, 0xFF2E7D32, v -> {
            Call c = primary();
            if (c != null) c.answer(VideoProfile.STATE_AUDIO_ONLY);
        });
        end = button(R.drawable.ic_call_end, 0xFFC62828, v -> {
            Call c = primary();
            if (c == null) return;
            if (c.getDetails().getState() == Call.STATE_RINGING) c.reject(false, null);
            else c.disconnect();
        });
        for (View v : new View[]{mute, keys, expand, answer, end}) pill.addView(v);

        keypad = new GridLayout(this);
        keypad.setColumnCount(3);
        keypad.setPadding(dp(8), dp(8), dp(8), dp(8));
        keypad.setBackground(rounded(panel, dp(24)));
        for (char k : "123456789*0#".toCharArray()) {
            TextView t = new TextView(this);
            t.setText(String.valueOf(k));
            t.setTextColor(0xFFFFFFFF);
            t.setTextSize(22);
            t.setGravity(Gravity.CENTER);
            t.setBackground(circle(0x33FFFFFF));
            GridLayout.LayoutParams p = new GridLayout.LayoutParams();
            p.width = dp(56);
            p.height = dp(56);
            p.setMargins(dp(4), dp(4), dp(4), dp(4));
            t.setLayoutParams(p);
            t.setOnClickListener(v -> {
                Call c = primary();
                if (c == null) return;
                c.playDtmfTone(k);
                ui.postDelayed(c::stopDtmfTone, 150);
            });
            keypad.addView(t);
        }
        keypad.setVisibility(View.GONE);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        SharedPreferences prefs = Switcher.prefs(this);
        lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        // The window grows when the keypad opens; without this the system animates the pill sliding.
        lp.setCanPlayMoveAnimation(false);
        // Bottom centre by default. y counts from the edge the pill is anchored to.
        atTop = "top".equals(prefs.getString("call_overlay_edge", "bottom"));
        lp.x = prefs.getInt("call_overlay_x", 0);
        lp.y = prefs.getInt("call_overlay_y", dp(16));
        lp.setTitle("Call overlay");
        arrange();
        wm.addView(root, lp);
        root.post(this::snapToEdge); // also fixes a position saved before edges existed
    }

    /** Puts the keypad on the side away from the anchored edge, so opening it never moves the pill. */
    private void arrange() {
        root.removeAllViews();
        // WRAP_CONTENT, or a vertical LinearLayout stretches the pill to the keypad's width.
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        if (atTop) {
            kp.topMargin = dp(8);
            root.addView(pill, pp);
            root.addView(keypad, kp);
        } else {
            kp.bottomMargin = dp(8);
            root.addView(keypad, kp);
            root.addView(pill, pp);
        }
        lp.gravity = (atTop ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
    }

    /** Anchors the window to the screen edge nearer the pill, keeping the pill where it is, and saves that. */
    private void snapToEdge() {
        if (root == null) return;
        android.view.WindowMetrics m = wm.getCurrentWindowMetrics();
        int h = m.getBounds().height();
        // y is measured inside the system bars (status bar at the top, dock at the bottom), not from the edge.
        android.graphics.Insets bars = m.getWindowInsets().getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars());
        int[] at = new int[2];
        pill.getLocationOnScreen(at);
        int top = at[1], bottom = top + pill.getHeight();
        boolean nearTop = top + bottom < h;
        if (nearTop != atTop) {
            atTop = nearTop;
            lp.y = Math.max(0, atTop ? top - bars.top : h - bars.bottom - bottom);
            arrange();
            wm.updateViewLayout(root, lp);
        }
        Switcher.prefs(this).edit().putString("call_overlay_edge", atTop ? "top" : "bottom")
                .putInt("call_overlay_x", lp.x).putInt("call_overlay_y", lp.y).apply();
    }

    /** Slides the keypad out of (or back into) the pill, on the side away from the anchored edge. */
    private void showKeypad(boolean show) {
        float tucked = atTop ? -dp(16) : dp(16);
        keypad.animate().cancel();
        if (show) {
            keypad.setAlpha(0f);
            keypad.setTranslationY(tucked);
            keypad.setVisibility(View.VISIBLE);
            keypad.animate().alpha(1f).translationY(0f).setDuration(150).start();
        } else if (keypad.getVisibility() == View.VISIBLE) {
            keypad.animate().alpha(0f).translationY(tucked).setDuration(120)
                    .withEndAction(() -> keypad.setVisibility(View.GONE)).start();
        }
    }

    private void hide() {
        ui.removeCallbacks(tick);
        ui.removeCallbacks(hide);
        if (root != null) {
            wm.removeView(root);
            root = null;
        }
    }

    /** Asks the daemon for the full call screen: it intercepts this launch and opens the dialer's instead. */
    private void openCallScreen() {
        startActivity(new Intent(this, ShowCallScreen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Moves the window by its text; the position is kept for the next call. */
    private final class Drag implements View.OnTouchListener {
        private float downX, downY;
        private int startX, startY;

        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    lp.x = startX + Math.round(e.getRawX() - downX);
                    int dy = Math.round(e.getRawY() - downY);
                    lp.y = Math.max(0, startY + (atTop ? dy : -dy)); // y counts from the anchored edge
                    wm.updateViewLayout(root, lp);
                    return true;
                case MotionEvent.ACTION_UP:
                    snapToEdge();
                    return true;
                default:
                    return false;
            }
        }
    }
}
