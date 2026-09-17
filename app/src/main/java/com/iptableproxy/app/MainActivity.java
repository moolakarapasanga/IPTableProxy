package com.iptableproxy.app;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.Spanned;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * IPTable Proxy — redirects the device's outbound HTTP (80) and HTTPS (443)
 * traffic to a proxy of your choice using root iptables NAT rules.
 *
 * All root work is done by piping commands into a raw "su" shell
 * (Runtime.exec("su")), exactly mirroring what you would type by hand.
 */
public class MainActivity extends Activity {

    // ---- Status colours (ARGB) ----
    private static final int COLOR_GREEN   = 0xFF34D399;
    private static final int COLOR_RED     = 0xFFF87171;
    private static final int COLOR_NEUTRAL = 0xFF8A93A8;

    // Strict IPv4 matcher: four octets, each 0–255.
    private static final Pattern IPV4 = Pattern.compile(
            "^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");

    private EditText etIp, etPort;
    private Button btnStart, btnStop, btnRoot;
    private TextView tvStatus;

    private ExecutorService exec;
    private Handler main;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        exec = Executors.newSingleThreadExecutor();
        main = new Handler(Looper.getMainLooper());

        etIp     = findViewById(R.id.et_ip);
        etPort   = findViewById(R.id.et_port);
        btnStart = findViewById(R.id.btn_start);
        btnStop  = findViewById(R.id.btn_stop);
        btnRoot  = findViewById(R.id.btn_root_check);
        tvStatus = findViewById(R.id.tv_status);

        // IP field: allow only digits and dots.
        etIp.setFilters(new InputFilter[]{ allowOnly(true) });
        // Port field: digits only, max 5 chars (65535).
        etPort.setFilters(new InputFilter[]{ new InputFilter.LengthFilter(5), allowOnly(false) });

        btnStart.setOnClickListener(v -> runStart());
        btnStop.setOnClickListener(v -> runStop());
        btnRoot.setOnClickListener(v -> runRootCheck());

        setStatus("Idle — enter proxy IP and port, then Start.", COLOR_NEUTRAL);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (exec != null) exec.shutdownNow();
    }

    // ------------------------------------------------------------------
    // Input filter factory: digits (+ optional dot) only.
    // ------------------------------------------------------------------
    private static InputFilter allowOnly(final boolean allowDot) {
        return new InputFilter() {
            @Override
            public CharSequence filter(CharSequence source, int start, int end,
                                       Spanned dest, int dstart, int dend) {
                for (int i = start; i < end; i++) {
                    char c = source.charAt(i);
                    if (Character.isDigit(c)) continue;
                    if (allowDot && c == '.') continue;
                    return ""; // reject this character
                }
                return null; // accept as-is
            }
        };
    }

    // ------------------------------------------------------------------
    // Validation (static + pure, so it is unit-testable).
    // ------------------------------------------------------------------
    static boolean isValidIpv4(String s) {
        return s != null && IPV4.matcher(s).matches();
    }

    static boolean isValidPort(String s) {
        if (s == null || s.isEmpty()) return false;
        try {
            int p = Integer.parseInt(s);
            return p >= 1 && p <= 65535;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Command builders (static + pure, so they are unit-testable).
    // ------------------------------------------------------------------
    static List<String> buildStartCommands(String ip, String port) {
        String dest = ip + ":" + port;
        List<String> c = new ArrayList<>();
        // Redirect HTTP
        c.add("iptables -t nat -A OUTPUT -p tcp --dport 80 -j DNAT --to-destination " + dest);
        // Redirect HTTPS
        c.add("iptables -t nat -A OUTPUT -p tcp --dport 443 -j DNAT --to-destination " + dest);
        return c;
    }

    static List<String> buildStopCommands() {
        return new ArrayList<>(Arrays.asList(
                "iptables -t nat -F",
                "iptables -F"));
    }

    static List<String> buildRootCheckCommands() {
        return new ArrayList<>(Arrays.asList(
                "id",
                "command -v iptables || echo IPTABLES_MISSING"));
    }

    // ------------------------------------------------------------------
    // Button actions.
    // ------------------------------------------------------------------
    private void runStart() {
        final String ip = etIp.getText().toString().trim();
        final String port = etPort.getText().toString().trim();

        if (!isValidIpv4(ip)) {
            toast("Enter a valid IPv4 address, e.g. 192.168.1.3");
            etIp.requestFocus();
            return;
        }
        if (!isValidPort(port)) {
            toast("Enter a valid port (1–65535)");
            etPort.requestFocus();
            return;
        }

        setBusy(true);
        setStatus("Starting proxy…", COLOR_NEUTRAL);
        final List<String> cmds = buildStartCommands(ip, port);
        exec.execute(() -> {
            final ShellResult r = runAsRoot(cmds);
            main.post(() -> {
                setBusy(false);
                if (r.code == 0) {
                    setStatus("● PROXY ACTIVE\nHTTP 80 & HTTPS 443  →  " + ip + ":" + port,
                            COLOR_GREEN);
                    toast("Proxy started");
                } else {
                    setStatus("✕ Failed to start\n" +
                            firstNonEmpty(r.err, r.out, "exit code " + r.code), COLOR_RED);
                }
            });
        });
    }

    private void runStop() {
        setBusy(true);
        setStatus("Stopping proxy / flushing rules…", COLOR_NEUTRAL);
        final List<String> cmds = buildStopCommands();
        exec.execute(() -> {
            final ShellResult r = runAsRoot(cmds);
            main.post(() -> {
                setBusy(false);
                if (r.code == 0) {
                    setStatus("○ Proxy STOPPED\nnat & filter chains flushed", COLOR_RED);
                    toast("Proxy stopped");
                } else {
                    setStatus("✕ Failed to stop\n" +
                            firstNonEmpty(r.err, r.out, "exit code " + r.code), COLOR_RED);
                }
            });
        });
    }

    private void runRootCheck() {
        setBusy(true);
        setStatus("Checking root access…", COLOR_NEUTRAL);
        exec.execute(() -> {
            final ShellResult r = runAsRoot(buildRootCheckCommands());
            final boolean rooted = r.out != null && r.out.contains("uid=0");
            final boolean hasIptables = r.out != null && !r.out.contains("IPTABLES_MISSING");
            main.post(() -> {
                setBusy(false);
                if (rooted) {
                    String extra = hasIptables
                            ? "iptables is available"
                            : "⚠ iptables not found in PATH";
                    setStatus("✔ ROOT GRANTED (uid=0)\n" + extra, COLOR_GREEN);
                    toast("Device is rooted — su granted");
                } else {
                    setStatus("✕ NOT ROOTED / su denied\n" +
                            firstNonEmpty(r.err, r.out, "no su binary or permission denied"),
                            COLOR_RED);
                    toast("Root not available");
                }
            });
        });
    }

    // ------------------------------------------------------------------
    // Raw "su" execution. Commands are piped into an interactive root
    // shell; stdout/stderr are drained on separate threads to avoid the
    // classic pipe-buffer deadlock.
    // ------------------------------------------------------------------
    private ShellResult runAsRoot(List<String> commands) {
        Process process = null;
        try {
            process = Runtime.getRuntime().exec("su");
            final Process p = process;
            final StringBuilder out = new StringBuilder();
            final StringBuilder err = new StringBuilder();

            Thread tOut = new Thread(() -> drain(p.getInputStream(), out));
            Thread tErr = new Thread(() -> drain(p.getErrorStream(), err));
            tOut.start();
            tErr.start();

            DataOutputStream os = new DataOutputStream(p.getOutputStream());
            for (String c : commands) {
                os.writeBytes(c + "\n");
            }
            os.writeBytes("exit\n");
            os.flush();
            os.close();

            int code = p.waitFor();
            tOut.join(3000);
            tErr.join(3000);
            return new ShellResult(code, out.toString().trim(), err.toString().trim());
        } catch (Exception e) {
            // Most commonly: "su" binary not present -> IOException.
            return new ShellResult(-1, "", e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()));
        } finally {
            if (process != null) process.destroy();
        }
    }

    private static void drain(InputStream is, StringBuilder sb) {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Exception ignored) {
            // stream closed / process gone — nothing useful to do.
        }
    }

    // ------------------------------------------------------------------
    // Small UI helpers.
    // ------------------------------------------------------------------
    private void setBusy(boolean busy) {
        boolean enabled = !busy;
        btnStart.setEnabled(enabled);
        btnStop.setEnabled(enabled);
        btnRoot.setEnabled(enabled);
        etIp.setEnabled(enabled);
        etPort.setEnabled(enabled);
    }

    private void setStatus(String text, int color) {
        tvStatus.setText(text);
        tvStatus.setTextColor(color);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null) {
                String t = v.trim();
                if (!t.isEmpty()) return t;
            }
        }
        return "";
    }

    /** Result of a root shell invocation. */
    static final class ShellResult {
        final int code;
        final String out;
        final String err;

        ShellResult(int code, String out, String err) {
            this.code = code;
            this.out = out;
            this.err = err;
        }
    }
}
