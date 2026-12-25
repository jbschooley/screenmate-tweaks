package tech.bitzero.screenmatetweaks;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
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

    private Spinner file;
    private Button apply;
    private TextView fixStatus, log;
    private android.widget.Switch stateLog;
    private Spinner trigger;
    private static final String[] TRIGGERS = {"power", "lock"};
    private int pad;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        root.addView(heading("Screenmate fixes"));
        root.addView(feature("lockwatch", "Phone Bluetooth",
                "Disconnect my phone's Bluetooth when I leave the car, and reconnect it when I'm back\n"
                + "The screen only connects the phone at boot, so it otherwise stays connected until the car sleeps."));
        trigger = new Spinner(this);
        ArrayAdapter<String> triggers = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new String[]{
                "When the car powers off, even with someone inside; reconnect when it wakes",
                "When the car is locked from outside (key card, walk-away, phone key, app); reconnect on unlock"});
        triggers.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        trigger.setAdapter(triggers);
        String savedTrigger = Switcher.prefs(this).getString("bttrigger", "power");
        trigger.setSelection(java.util.Arrays.asList(TRIGGERS).indexOf(savedTrigger));
        trigger.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, android.view.View v, int i, long id) {
                if (TRIGGERS[i].equals(Switcher.prefs(MainActivity.this).getString("bttrigger", "power"))) return; // initial layout
                Switcher.prefs(MainActivity.this).edit().putString("bttrigger", TRIGGERS[i]).apply();
                restartWatch("Bluetooth trigger");
            }

            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        trigger.setPadding(3 * pad, 0, 0, 0); // under the Bluetooth switch it depends on
        trigger.setEnabled(Switcher.prefs(this).getBoolean("lockwatch", false));
        root.addView(trigger);
        stateLog = feature("lockwatchlog", "Car state log", "Log car states\n"
                + "Every change in lock status, gear, power state and the phone's connection, one line each, to "
                + Switcher.DIR + "/lockwatch.log. Disconnects, reconnects and errors are logged either way.");
        stateLog.setPadding(3 * pad, pad, 0, pad); // under the Bluetooth switch it depends on
        stateLog.setEnabled(Switcher.prefs(this).getBoolean("lockwatch", false));
        root.addView(stateLog);
        root.addView(feature("windows", "Freeform windows",
                "Reopen apps I left in freeform in freeform, where they were\n"
                + "Android on this screen saves window positions but never applies them. Apps opened from the "
                + "launcher, and the call screen, are reopened with their last freeform position; fullscreen apps "
                + "are left alone."));
        root.addView(feature("calloverlay", "Call overlay",
                "Show calls in a small overlay instead of the full call screen\n"
                + "A pill with the caller, answer, end, mute and keypad buttons, which you can drag anywhere. "
                + "Its expand button opens the full call screen."));
        fixStatus = new TextView(this);
        fixStatus.setTextIsSelectable(true);
        root.addView(fixStatus);

        TextView wifi = heading("Wi-Fi calibration file");
        wifi.setPadding(0, 2 * pad, 0, 0);
        root.addView(wifi);
        TextView note = new TextView(this);
        note.setText("The saved choice is re-applied after every boot (the modem restarts, so Wi-Fi and LTE drop for about 10 s).");
        note.setTextSize(16);
        root.addView(note);

        file = new Spinner(this);
        ArrayAdapter<String> files = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, LABELS);
        files.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        file.setAdapter(files);
        file.setSelection(java.util.Arrays.asList(Switcher.CHOICES).indexOf(Switcher.saved(this)));
        root.addView(file);

        apply = new Button(this);
        apply.setText("Apply");
        apply.setOnClickListener(v -> applySelected());
        root.addView(apply);

        log = new TextView(this);
        log.setTextIsSelectable(true);
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        root.addView(log);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    private TextView heading(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(22);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    /** A switch for one daemon feature (pref key); changing it restarts the daemon with the new set. */
    private android.widget.Switch feature(String key, String name, String text) {
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setText(text);
        sw.setTextSize(16);
        sw.setPadding(0, pad, 0, pad);
        sw.setChecked(Switcher.prefs(this).getBoolean(key, false));
        sw.setOnCheckedChangeListener((v, on) -> {
            Switcher.prefs(this).edit().putBoolean(key, on).apply();
            if (key.equals("lockwatch")) { stateLog.setEnabled(on); trigger.setEnabled(on); }
            show(fixStatus, (on ? "Turning on " : "Turning off ") + name + " …");
            restartWatch(name);
        });
        return sw;
    }

    private void restartWatch(String name) {
        background(fixStatus, () -> show(fixStatus, name + ": " + Switcher.startWatch(this, AUTH_WAIT_MS).trim()));
    }

    @Override protected void onResume() {
        super.onResume();
        background(log, () -> show(log, Switcher.status(this, AUTH_WAIT_MS)));
    }

    private void applySelected() {
        String choice = Switcher.CHOICES[file.getSelectedItemPosition()];
        Switcher.prefs(this).edit().putString("choice", choice).apply();
        apply.setEnabled(false);
        show(log, "Applying " + choice + " …");
        background(log, () -> {
            show(log, Switcher.startApply(this, choice, AUTH_WAIT_MS));
            // The script runs detached; follow its log until it reports OK or ERROR (about 1 minute).
            for (int i = 0; i < 40; i++) {
                Thread.sleep(3000);
                String s;
                try { s = Switcher.status(this, 0); } catch (Exception e) { continue; } // adbd blips during modem restart
                show(log, s);
                if (s.contains(" OK ") || s.contains("ERROR")) break;
            }
        });
    }

    private interface Work { void run() throws Exception; }

    /** Runs w off the UI thread; an error is shown in where. */
    private void background(TextView where, Work w) {
        new Thread(() -> {
            try { w.run(); } catch (Exception e) { show(where, "Error: " + e); }
            runOnUiThread(() -> apply.setEnabled(true));
        }).start();
    }

    private void show(TextView where, String s) {
        runOnUiThread(() -> where.setText(s));
    }
}
