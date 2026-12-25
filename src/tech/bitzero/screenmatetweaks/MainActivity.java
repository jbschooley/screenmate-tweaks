package tech.bitzero.screenmatetweaks;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    // Short notes from the 2026-12-24 garage tests (see NOTES.md); shown next to each choice.
    private static final String[] LABELS = {
            "Stock (bdwlan.bin) – factory file. 2.4 GHz marginal (28% pings), 5 GHz poor",
            "111 – 5 GHz good (98% pings). 2.4 GHz didn't connect",
            "10e – 5 GHz good (94% pings). 2.4 GHz didn't connect",
            "203 – best in tests: 5 GHz 99% pings, 2.4 GHz as good as stock",
    };
    private static final int AUTH_WAIT_MS = 120_000; // first use: time to tap "Allow" on the prompt

    private RadioGroup group;
    private Button apply;
    private TextView log;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Wi-Fi calibration file\nThe saved choice is re-applied after every boot (the modem restarts, so Wi-Fi and LTE drop for about 40 s).");
        title.setTextSize(18);
        root.addView(title);

        group = new RadioGroup(this);
        String saved = Switcher.saved(this);
        for (int i = 0; i < Switcher.CHOICES.length; i++) {
            RadioButton r = new RadioButton(this);
            r.setId(View.generateViewId());
            r.setText(LABELS[i]);
            r.setTextSize(16);
            r.setTag(Switcher.CHOICES[i]);
            group.addView(r);
            if (Switcher.CHOICES[i].equals(saved)) r.setChecked(true);
        }
        root.addView(group);

        apply = new Button(this);
        apply.setText("Apply");
        apply.setOnClickListener(v -> applySelected());
        root.addView(apply);

        root.addView(feature("lockwatch", pad, "Phone Bluetooth",
                "Disconnect my phone's Bluetooth when the car walk-away locks, and reconnect it on unlock\n"
                + "The screen only connects the phone at boot, so it otherwise stays connected until the car sleeps. "
                + "Car states are logged to " + Switcher.DIR + "/lockwatch.log."));
        root.addView(feature("windows", pad, "Freeform windows",
                "Reopen apps I left in freeform in freeform, where they were\n"
                + "Android on this screen saves window positions but never applies them. Apps opened from the "
                + "launcher, and the call screen, are reopened with their last freeform position; fullscreen apps "
                + "are left alone."));

        log = new TextView(this);
        log.setTextIsSelectable(true);
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        root.addView(log);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    /** A switch for one daemon feature (pref key); changing it restarts the daemon with the new set. */
    private android.widget.Switch feature(String key, int pad, String name, String text) {
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setText(text);
        sw.setTextSize(16);
        sw.setPadding(0, pad, 0, pad);
        sw.setChecked(Switcher.prefs(this).getBoolean(key, false));
        sw.setOnCheckedChangeListener((v, on) -> {
            Switcher.prefs(this).edit().putBoolean(key, on).apply();
            show((on ? "Turning on " : "Turning off ") + name + " …");
            background(() -> show(name + ": " + Switcher.startWatch(this, AUTH_WAIT_MS).trim()));
        });
        return sw;
    }

    @Override protected void onResume() {
        super.onResume();
        background(() -> show(Switcher.status(this, AUTH_WAIT_MS)));
    }

    private void applySelected() {
        RadioButton r = findViewById(group.getCheckedRadioButtonId());
        if (r == null) return;
        String choice = (String) r.getTag();
        Switcher.prefs(this).edit().putString("choice", choice).apply();
        apply.setEnabled(false);
        show("Applying " + choice + " …");
        background(() -> {
            show(Switcher.startApply(this, choice, AUTH_WAIT_MS));
            // The script runs detached; follow its log until it reports OK or ERROR (about 1 minute).
            for (int i = 0; i < 40; i++) {
                Thread.sleep(3000);
                String s;
                try { s = Switcher.status(this, 0); } catch (Exception e) { continue; } // adbd blips during modem restart
                show(s);
                if (s.contains(" OK ") || s.contains("ERROR")) break;
            }
        });
    }

    private interface Work { void run() throws Exception; }

    private void background(Work w) {
        new Thread(() -> {
            try { w.run(); } catch (Exception e) { show("Error: " + e); }
            runOnUiThread(() -> apply.setEnabled(true));
        }).start();
    }

    private void show(String s) {
        runOnUiThread(() -> log.setText(s));
    }
}
