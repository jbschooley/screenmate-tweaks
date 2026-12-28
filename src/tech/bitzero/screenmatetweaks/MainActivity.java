package tech.bitzero.screenmatetweaks;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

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
    private TextView fixStatus, log, diagLog;
    private String lastDiag = "";
    private android.widget.Switch stateLog, retry;
    private final java.util.List<Spinner> btModes = new java.util.ArrayList<>();
    // Same order as LockWatch.CONNECT_MODES and DISCONNECT_MODES.
    private static final String[] CONNECT_LABELS = {
            "The driver door opens",
            "The car wakes (also remote climate and app wake-ups)",
            "The car is unlocked",
            "Any door opens (also loading the trunk or back seat)",
            "The driver sits down (seated, door closed)",
            "Anyone sits down, in any seat",
            "Never (only disconnect)",
    };
    private static final String[] DISCONNECT_LABELS = {
            "The car powers off or is locked from outside",
            "The car powers off (not while climate keeps it on)",
            "The car is locked from outside",
            "Nobody is in the car (seats empty, doors closed)",
    };
    private int pad;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        root.addView(heading("Screenmate fixes"));
        root.addView(feature("lockwatch", "Phone Bluetooth",
                "Disconnect my phone's Bluetooth when I leave the car, and reconnect it when I get back in\n"
                + "Screenmate only connects the phone at boot, so it otherwise stays connected until the car sleeps. "
                + "It only reconnects a phone it disconnected."));
        root.addView(mode("btdisconnect", "Disconnect my phone when", LockWatch.DISCONNECT_MODES, DISCONNECT_LABELS));
        root.addView(mode("btconnect", "Reconnect it when", LockWatch.CONNECT_MODES, CONNECT_LABELS));
        retry = feature("btretry", "Keep retrying", "Keep trying to connect\n"
                + "Try again every 30 s while the connect condition lasts, until the phone connects. Off: one try "
                + "each time it starts, so a phone you leave disconnected on purpose stays that way.");
        retry.setPadding(3 * pad, pad, 0, pad);
        root.addView(retry);
        stateLog = feature("lockwatchlog", "Car state log", "Log car states\n"
                + "Every change in power state, lock status, doors, seats, gear and the phone's connection, one line each, to "
                + Switcher.DIR + "/lockwatch.log. Disconnects, reconnects and errors are logged either way.");
        stateLog.setPadding(3 * pad, pad, 0, pad); // under the Bluetooth switch it depends on
        btEnabled(Switcher.prefs(this).getBoolean("lockwatch", false));
        root.addView(stateLog);
        root.addView(feature("windows", "Freeform windows",
                "Reopen apps I left in freeform in freeform, where they were\n"
                + "Android on Screenmate saves window positions but never applies them. Apps opened from the "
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

        TextView country = heading("Wi-Fi country");
        country.setPadding(0, 2 * pad, 0, 0);
        root.addView(country);
        TextView countryNote = new TextView(this);
        countryNote.setText("Force the Wi-Fi country code, for countries where Screenmate's hotspot gets no 5 GHz "
                + "channels. Two letters (US, DE, …), 00 for world mode, or empty to let Screenmate choose. Re-applied "
                + "after every boot; Wi-Fi restarts, so it drops for a few seconds. Another country's code may not "
                + "follow your local radio rules.");
        countryNote.setTextSize(16);
        root.addView(countryNote);
        android.widget.EditText code = new android.widget.EditText(this);
        code.setSingleLine();
        code.setHint("Screenmate's choice");
        code.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.AllCaps(), new android.text.InputFilter.LengthFilter(2)});
        code.setText(Switcher.country(this));
        root.addView(code);
        Button setCountry = new Button(this);
        setCountry.setText("Set");
        root.addView(setCountry);
        TextView countryStatus = new TextView(this);
        countryStatus.setTextIsSelectable(true);
        root.addView(countryStatus);
        setCountry.setOnClickListener(v -> {
            String cc = code.getText().toString().trim();
            if (!Switcher.validCountry(cc)) { countryStatus.setText("Use two letters, 00, or leave it empty."); return; }
            Switcher.prefs(this).edit().putString("country", cc).apply();
            show(countryStatus, "Setting the Wi-Fi country …");
            background(countryStatus, () -> show(countryStatus, Switcher.setCountry(this, cc, AUTH_WAIT_MS).trim()));
        });

        TextView ttlHeading = heading("Default TTL / Hop Limit");
        ttlHeading.setPadding(0, 2 * pad, 0, 0);
        root.addView(ttlHeading);
        TextView ttlNote = new TextView(this);
        ttlNote.setText("Override IPv4 default TTL and IPv6 hop_limit on all interfaces (1–255, e.g. 65), or leave "
                + "empty for stock (64). Re-applied after every boot.");
        ttlNote.setTextSize(16);
        root.addView(ttlNote);
        android.widget.EditText ttlInput = new android.widget.EditText(this);
        ttlInput.setSingleLine();
        ttlInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        ttlInput.setHint("64 (default)");
        ttlInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(3)});
        ttlInput.setText(Switcher.ttl(this));
        root.addView(ttlInput);
        Button setTtl = new Button(this);
        setTtl.setText("Set");
        root.addView(setTtl);
        TextView ttlStatus = new TextView(this);
        ttlStatus.setTextIsSelectable(true);
        root.addView(ttlStatus);
        setTtl.setOnClickListener(v -> {
            String val = ttlInput.getText().toString().trim();
            if (!Switcher.validTtl(val)) { ttlStatus.setText("Use a number from 1 to 255, or leave it empty."); return; }
            Switcher.prefs(this).edit().putString("ttl", val).apply();
            show(ttlStatus, "Setting TTL …");
            background(ttlStatus, () -> show(ttlStatus, Switcher.setTtl(this, val, AUTH_WAIT_MS).trim()));
        });

        TextView diag = heading("Diagnostics & log");
        diag.setPadding(0, 2 * pad, 0, 0);
        root.addView(diag);
        TextView diagNote = new TextView(this);
        diagNote.setText("Shows watcher status, app permissions, car/Bluetooth events, and call overlay logs.");
        diagNote.setTextSize(16);
        root.addView(diagNote);
        LinearLayout diagButtons = new LinearLayout(this);
        diagButtons.setOrientation(LinearLayout.HORIZONTAL);
        Button refreshDiag = new Button(this);
        refreshDiag.setText("Refresh log");
        refreshDiag.setOnClickListener(v -> refreshDiagnostics());
        Button copyDiag = new Button(this);
        copyDiag.setText("Copy log");
        copyDiag.setOnClickListener(v -> copyDiagnostics());
        Button shareDiag = new Button(this);
        shareDiag.setText("Share / Save log");
        shareDiag.setOnClickListener(v -> shareDiagnostics());
        diagButtons.addView(refreshDiag);
        diagButtons.addView(copyDiag);
        diagButtons.addView(shareDiag);
        root.addView(diagButtons);
        diagLog = new TextView(this);
        diagLog.setTextIsSelectable(true);
        diagLog.setTypeface(android.graphics.Typeface.MONOSPACE);
        diagLog.setTextSize(12);
        root.addView(diagLog);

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
            if (key.equals("lockwatch")) btEnabled(on);
            show(fixStatus, (on ? "Turning on " : "Turning off ") + name + " …");
            background(fixStatus, () -> show(fixStatus, name + ": " + Switcher.startWatch(this, AUTH_WAIT_MS).trim()));
        });
        return sw;
    }

    /** A labelled dropdown for one of the watcher's modes (pref key); a change restarts the daemon. */
    private LinearLayout mode(String key, String name, java.util.List<String> modes, String[] labels) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(3 * pad, pad / 2, 0, pad / 2);
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(16);
        row.addView(t);
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(a);
        sp.setSelection(modes.indexOf(Switcher.mode(this, key, modes)), false);
        sp.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, android.view.View v, int i, long id) {
                if (modes.get(i).equals(Switcher.mode(MainActivity.this, key, modes))) return; // initial selection
                Switcher.prefs(MainActivity.this).edit().putString(key, modes.get(i)).apply();
                show(fixStatus, name + ": " + labels[i] + " …");
                background(fixStatus, () -> show(fixStatus, name + ": " + Switcher.startWatch(MainActivity.this, AUTH_WAIT_MS).trim()));
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        btModes.add(sp);
        row.addView(sp);
        return row;
    }

    /** The Bluetooth watcher's options only matter while it's on. */
    private void btEnabled(boolean on) {
        stateLog.setEnabled(on);
        retry.setEnabled(on);
        for (Spinner sp : btModes) sp.setEnabled(on);
    }

    @Override protected void onResume() {
        super.onResume();
        background(log, () -> show(log, Switcher.status(this, AUTH_WAIT_MS)));
        refreshDiagnostics();
    }

    private void refreshDiagnostics() {
        show(diagLog, "Loading diagnostics …");
        background(diagLog, () -> {
            String text = Switcher.diagnostics(this, AUTH_WAIT_MS);
            lastDiag = text;
            show(diagLog, text);
        });
    }

    private void copyDiagnostics() {
        if (lastDiag.isEmpty()) {
            Toast.makeText(this, "Tap Refresh log first", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Screenmate Tweaks log", lastDiag));
            Toast.makeText(this, "Log copied to clipboard", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareDiagnostics() {
        show(diagLog, "Collecting & saving diagnostics …");
        background(diagLog, () -> {
            String text = Switcher.diagnostics(this, AUTH_WAIT_MS);
            lastDiag = text;
            String savedMsg = "";
            try {
                savedMsg = Switcher.saveDiagnostics(this, text, 0).trim() + "\n\n";
            } catch (Exception ignored) { }
            show(diagLog, savedMsg + text);
            runOnUiThread(() -> {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_SUBJECT, "Screenmate Tweaks log");
                send.putExtra(Intent.EXTRA_TEXT, text);
                try {
                    startActivity(Intent.createChooser(send, "Share diagnostic log"));
                } catch (Exception e) {
                    Toast.makeText(this, "No share app found; saved to /sdcard/Download/", Toast.LENGTH_LONG).show();
                }
            });
        });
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
