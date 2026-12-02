package nl.iqbot.control;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * I-Qbot Control - a modern replacement for the 2006 J2ME MIDlet
 * "I-Droid01 Mobile Control" by RoboTech srl.
 *
 * Feature parity with the original phone client: connect over Bluetooth SPP,
 * drive the base, move the head, drive the eye/ear LEDs, speak phrases and
 * handle voice messages, read batteries and temperature. (The original phone
 * client registered only the INTERNAL capability, so it had no video either.)
 */
public class MainActivity extends Activity
        implements IqbotClient.Listener, IqbotClient.VideoListener {

    private static final int REQ_BT = 1001;

    private final IqbotClient client = new IqbotClient();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private BluetoothAdapter adapter;
    private final List<BluetoothDevice> devices = new ArrayList<BluetoothDevice>();

    private Spinner deviceSpinner;
    private Button connectButton;
    private TextView statusView;
    private TextView logView;
    private TextView readingsView;

    private int speed = Proto.SPEED_SLOW;
    private boolean travellingForward = true;
    private int panPos = Proto.HEAD_PAN_MAX / 2;
    private int tiltPos = Proto.HEAD_TILT_MAX / 2;
    private int messageSlot = 1;

    private CheckBox cbLeftEar, cbRightEar, cbLeftYellow, cbRightYellow;
    private CheckBox cbLeftRed, cbRightRed, cbLeftGreen, cbRightGreen;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        client.setListener(this);
        client.setVideoListener(this);
        client.rawDumpDir = getExternalFilesDir(null);

        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        adapter = bm == null ? null : bm.getAdapter();

        setContentView(buildUi());
        setupTitleBar();

        if (adapter == null) {
            setStatus("No Bluetooth adapter on this device", Color.RED);
            connectButton.setEnabled(false);
            return;
        }
        ensurePermission();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
        client.disconnect();
    }

    /* ------------------------------------------------------------------ */
    /* permissions                                                         */
    /* ------------------------------------------------------------------ */

    private void ensurePermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(
                        new String[] { Manifest.permission.BLUETOOTH_CONNECT }, REQ_BT);
                return;
            }
        }
        refreshDevices();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_BT) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            refreshDevices();
        } else {
            setStatus("Bluetooth permission denied", Color.RED);
            log("Without BLUETOOTH_CONNECT the paired-device list stays empty.");
        }
    }

    /* ------------------------------------------------------------------ */
    /* device list                                                         */
    /* ------------------------------------------------------------------ */

    private void refreshDevices() {
        devices.clear();
        List<String> labels = new ArrayList<String>();
        try {
            if (!adapter.isEnabled()) {
                setStatus("Bluetooth is off - switch it on in Settings", Color.RED);
            }
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                devices.add(d);
                String name = d.getName();
                labels.add((name == null ? "(unnamed)" : name) + "  " + d.getAddress());
            }
        } catch (SecurityException se) {
            setStatus("Bluetooth permission missing", Color.RED);
            return;
        }

        if (labels.isEmpty()) {
            labels.add("No paired devices - pair I-Droid01 first (PIN 0000)");
        }
        ArrayAdapter<String> ad = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        deviceSpinner.setAdapter(ad);

        // Preselect anything that looks like the robot.
        for (int i = 0; i < devices.size(); i++) {
            String n = null;
            try { n = devices.get(i).getName(); } catch (SecurityException ignored) { }
            if (n != null && n.toLowerCase().contains("droid")) {
                deviceSpinner.setSelection(i);
                break;
            }
        }
        if (!devices.isEmpty()) {
            setStatus("Ready - pick the robot and connect", Color.LTGRAY);
        }
    }

    /* ------------------------------------------------------------------ */
    /* connection                                                          */
    /* ------------------------------------------------------------------ */

    private void toggleConnection() {
        if (client.isConnected()) {
            io.execute(new Runnable() {
                public void run() { client.disconnect(); }
            });
            return;
        }
        int pos = deviceSpinner.getSelectedItemPosition();
        if (pos < 0 || pos >= devices.size()) {
            toast("Pair the robot in Android Settings first (PIN 0000)");
            return;
        }
        final BluetoothDevice device = devices.get(pos);
        setStatus("Connecting...", Color.YELLOW);
        connectButton.setEnabled(false);
        io.execute(new Runnable() {
            public void run() {
                try {
                    client.connect(device);
                } catch (IOException e) {
                    final String msg = e.getMessage();
                    ui.post(new Runnable() {
                        public void run() {
                            setStatus("Connect failed: " + msg, Color.RED);
                            connectButton.setEnabled(true);
                            connectButton.setText("Connect");
                        }
                    });
                } catch (SecurityException se) {
                    ui.post(new Runnable() {
                        public void run() {
                            setStatus("Permission denied while connecting", Color.RED);
                            connectButton.setEnabled(true);
                        }
                    });
                }
            }
        });
    }

    public void onConnected(final int caps, final int speedNeg) {
        ui.post(new Runnable() {
            public void run() {
                setStatus("Connected  (caps 0x" + Integer.toHexString(caps)
                        + ", " + speedNeg + " baud)", Color.GREEN);
                connectButton.setEnabled(true);
                connectButton.setText("Disconnect");
            }
        });
    }

    public void onDisconnected(final String reason) {
        ui.post(new Runnable() {
            public void run() {
                setStatus("Disconnected - " + reason, Color.LTGRAY);
                connectButton.setEnabled(true);
                connectButton.setText("Connect");
            }
        });
    }

    public void onLog(final String line) {
        log(line);
    }

    /* ------------------------------------------------------------------ */
    /* command plumbing                                                    */
    /* ------------------------------------------------------------------ */

    private interface Command {
        void run(IqbotClient c) throws IOException;
    }

    /** Runs a robot command off the UI thread, reporting failures in the log. */
    private void send(final String label, final Command cmd) {
        if (!client.isConnected()) {
            toast("Not connected");
            return;
        }
        io.execute(new Runnable() {
            public void run() {
                try {
                    cmd.run(client);
                } catch (IOException e) {
                    log(label + " failed: " + e.getMessage());
                } catch (RuntimeException e) {
                    log(label + " error: " + e);
                }
            }
        });
    }

    private void log(final String s) {
        ui.post(new Runnable() {
            public void run() {
                CharSequence old = logView.getText();
                String next = s + "\n" + old;
                if (next.length() > 4000) next = next.substring(0, 4000);
                logView.setText(next);
            }
        });
    }

    private void setStatus(String s, int colour) {
        statusView.setText(s);
        statusView.setTextColor(colour);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void showReadings(final String s) {
        ui.post(new Runnable() {
            public void run() { readingsView.setText(s); }
        });
    }

    /* ------------------------------------------------------------------ */
    /* UI construction                                                     */
    /* ------------------------------------------------------------------ */

    private static final int PAD = 12;

    /** Title bar: the app name with the robot alongside it. */
    private void setupTitleBar() {
        android.app.ActionBar ab = getActionBar();
        if (ab == null) return;
        float d = getResources().getDisplayMetrics().density;

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(this);
        name.setText(R.string.app_name);
        name.setTextSize(20f);
        name.setTextColor(Color.WHITE);
        bar.addView(name);

        android.widget.ImageView robot = new android.widget.ImageView(this);
        robot.setImageResource(R.drawable.robot);
        robot.setAdjustViewBounds(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, (int) (38 * d));
        lp.leftMargin = (int) (14 * d);
        bar.addView(robot, lp);

        ab.setDisplayShowTitleEnabled(false);
        ab.setDisplayShowCustomEnabled(true);
        ab.setCustomView(bar);
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(PAD, PAD, PAD, PAD);
        scroll.addView(root);

        /* --- connection --- */
        statusView = new TextView(this);
        statusView.setTextSize(15f);
        statusView.setText("Starting up");
        root.addView(statusView);

        deviceSpinner = new Spinner(this);
        root.addView(deviceSpinner);

        LinearLayout connRow = row(root);
        connectButton = button(connRow, "Connect", new Runnable() {
            public void run() { toggleConnection(); }
        });
        button(connRow, "Refresh", new Runnable() {
            public void run() { refreshDevices(); }
        });

        /* --- drive --- */
        header(root, "Drive");

        final Button speedButton = new Button(this);
        speedButton.setText("Speed: SLOW");
        speedButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                speed = (speed == Proto.SPEED_SLOW) ? Proto.SPEED_FAST : Proto.SPEED_SLOW;
                speedButton.setText(speed == Proto.SPEED_FAST ? "Speed: FAST" : "Speed: SLOW");
            }
        });
        root.addView(speedButton);

        LinearLayout fwdRow = row(root);
        holdButton(fwdRow, "^  Forward",
                new Runnable() {
                    public void run() {
                        travellingForward = true;
                        send("forward", new Command() {
                            public void run(IqbotClient c) throws IOException {
                                c.drive(true, speed);
                            }
                        });
                    }
                },
                new Runnable() { public void run() { sendStop(); } });

        LinearLayout turnRow = row(root);
        holdButton(turnRow, "<  Left",
                new Runnable() {
                    public void run() {
                        send("soft left", new Command() {
                            public void run(IqbotClient c) throws IOException {
                                c.curve(travellingForward, Proto.SOFT_LEFT);
                            }
                        });
                    }
                },
                new Runnable() { public void run() { sendStop(); } });
        holdButton(turnRow, "Right  >",
                new Runnable() {
                    public void run() {
                        send("soft right", new Command() {
                            public void run(IqbotClient c) throws IOException {
                                c.curve(travellingForward, Proto.SOFT_RIGHT);
                            }
                        });
                    }
                },
                new Runnable() { public void run() { sendStop(); } });

        LinearLayout hardRow = row(root);
        holdButton(hardRow, "<< Hard L",
                new Runnable() {
                    public void run() {
                        send("hard left", new Command() {
                            public void run(IqbotClient c) throws IOException {
                                c.curve(travellingForward, Proto.HARD_LEFT);
                            }
                        });
                    }
                },
                new Runnable() { public void run() { sendStop(); } });
        holdButton(hardRow, "Hard R >>",
                new Runnable() {
                    public void run() {
                        send("hard right", new Command() {
                            public void run(IqbotClient c) throws IOException {
                                c.curve(travellingForward, Proto.HARD_RIGHT);
                            }
                        });
                    }
                },
                new Runnable() { public void run() { sendStop(); } });

        LinearLayout backRow = row(root);
        holdButton(backRow, "v  Backward",
                new Runnable() {
                    public void run() {
                        travellingForward = false;
                        send("backward", new Command() {
                            public void run(IqbotClient c) throws IOException {
                                c.drive(false, speed);
                            }
                        });
                    }
                },
                new Runnable() { public void run() { sendStop(); } });

        Button stopButton = new Button(this);
        stopButton.setText("STOP");
        stopButton.setTextSize(20f);
        stopButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendStop(); }
        });
        root.addView(stopButton);

        /* --- turns, the same set the PC remote has --- */
        header(root, "Turn on the spot");
        subLabel(root, "Anticlockwise");
        LinearLayout spinRow1 = row(root);
        spinButton(spinRow1, "Spin", false, Proto.SPIN);
        spinButton(spinRow1, "45", false, Proto.SPIN_45);
        spinButton(spinRow1, "90", false, Proto.SPIN_90);
        spinButton(spinRow1, "135", false, Proto.SPIN_135);
        spinButton(spinRow1, "180", false, Proto.SPIN_180);
        subLabel(root, "Clockwise");
        LinearLayout spinRow2 = row(root);
        spinButton(spinRow2, "Spin", true, Proto.SPIN);
        spinButton(spinRow2, "45", true, Proto.SPIN_45);
        spinButton(spinRow2, "90", true, Proto.SPIN_90);
        spinButton(spinRow2, "135", true, Proto.SPIN_135);
        spinButton(spinRow2, "180", true, Proto.SPIN_180);

        buildDriveExtras(root);

        /* --- head --- */
        header(root, "Head");
        final TextView headPos = new TextView(this);
        headPos.setText(headLabel());
        root.addView(headPos);

        LinearLayout tiltRow = row(root);
        button(tiltRow, "Tilt up", new Runnable() {
            public void run() {
                tiltPos = Math.min(Proto.HEAD_TILT_MAX, tiltPos + 1);
                headPos.setText(headLabel());
                final int p = tiltPos;
                send("tilt up", new Command() {
                    public void run(IqbotClient c) throws IOException { c.headTilt(true, p); }
                });
            }
        });
        button(tiltRow, "Tilt down", new Runnable() {
            public void run() {
                tiltPos = Math.max(0, tiltPos - 1);
                headPos.setText(headLabel());
                final int p = tiltPos;
                send("tilt down", new Command() {
                    public void run(IqbotClient c) throws IOException { c.headTilt(false, p); }
                });
            }
        });

        LinearLayout panRow = row(root);
        button(panRow, "Pan left", new Runnable() {
            public void run() {
                panPos = Math.max(0, panPos - 1);
                headPos.setText(headLabel());
                final int p = panPos;
                send("pan left", new Command() {
                    public void run(IqbotClient c) throws IOException { c.headPan(true, p); }
                });
            }
        });
        button(panRow, "Pan right", new Runnable() {
            public void run() {
                panPos = Math.min(Proto.HEAD_PAN_MAX, panPos + 1);
                headPos.setText(headLabel());
                final int p = panPos;
                send("pan right", new Command() {
                    public void run(IqbotClient c) throws IOException { c.headPan(false, p); }
                });
            }
        });

        buildHeadExtras(root, headPos);

        /* --- LEDs --- */
        header(root, "Eyes and ears");
        LinearLayout ledL = row(root);
        cbLeftEar = check(ledL, "L ear");
        cbLeftYellow = check(ledL, "L yel");
        cbLeftRed = check(ledL, "L red");
        cbLeftGreen = check(ledL, "L grn");
        LinearLayout ledR = row(root);
        cbRightEar = check(ledR, "R ear");
        cbRightYellow = check(ledR, "R yel");
        cbRightRed = check(ledR, "R red");
        cbRightGreen = check(ledR, "R grn");

        LinearLayout ledAct = row(root);
        button(ledAct, "On", new Runnable() {
            public void run() {
                final int m = ledMask();
                send("led on", new Command() {
                    public void run(IqbotClient c) throws IOException { c.ledOn(m); }
                });
            }
        });
        button(ledAct, "Off", new Runnable() {
            public void run() {
                final int m = ledMask();
                send("led off", new Command() {
                    public void run(IqbotClient c) throws IOException { c.ledOff(m); }
                });
            }
        });
        button(ledAct, "Blink", new Runnable() {
            public void run() {
                final int m = ledMask();
                send("led blink", new Command() {
                    public void run(IqbotClient c) throws IOException { c.ledBlink(m); }
                });
            }
        });

        buildLedExtras(root);

        /* --- voice --- */
        header(root, "Voice");
        buildVoicePickers(root);

        subLabel(root, "Messages");
        final TextView slotLabel = new TextView(this);
        slotLabel.setText("Message slot: 1 of " + Proto.MAX_MESSAGE);
        root.addView(slotLabel);
        SeekBar slotBar = new SeekBar(this);
        slotBar.setMax(Proto.MAX_MESSAGE);
        slotBar.setProgress(1);
        slotBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                messageSlot = Math.max(1, v);
                slotLabel.setText("Message slot: " + messageSlot + " of " + Proto.MAX_MESSAGE);
            }
            public void onStartTrackingTouch(SeekBar sb) { }
            public void onStopTrackingTouch(SeekBar sb) { }
        });
        root.addView(slotBar);

        LinearLayout msgRow = row(root);
        msgButton(msgRow, "Play", Proto.MSG_PLAY);
        msgButton(msgRow, "Record", Proto.MSG_RECORD);
        msgButton(msgRow, "Delete", Proto.MSG_DELETE);
        msgButton(msgRow, "Stop", Proto.MSG_STOP);

        buildArmsSection(root);

        buildVideoSection(root);

        buildCameraExtras(root);

        /* --- readings --- */
        header(root, "Status");
        readingsView = new TextView(this);
        readingsView.setText("No readings yet");
        root.addView(readingsView);
        LinearLayout readRow = row(root);
        button(readRow, "Read batteries", new Runnable() {
            public void run() { readBatteries(); }
        });
        button(readRow, "Read temp", new Runnable() {
            public void run() { readTemperature(); }
        });

        /* --- log --- */
        buildSensorsSection(root);

        buildLcdSection(root);

        buildFilesSection(root);

        buildProgramsSection(root);

        buildSystemSection(root);

        header(root, "Protocol log");
        logView = new TextView(this);
        logView.setTextSize(11f);
        logView.setTextColor(Color.LTGRAY);
        root.addView(logView);

        return scroll;
    }

    /* ------------------------------------------------------------------ */
    /* actions                                                             */
    /* ------------------------------------------------------------------ */

    private void sendStop() {
        send("stop", new Command() {
            public void run(IqbotClient c) throws IOException { c.stop(); }
        });
    }

    private void readBatteries() {
        send("battery", new Command() {
            public void run(IqbotClient c) throws IOException {
                int[] b = c.readBatteries();
                if (b == null) {
                    showReadings("Battery read failed");
                    return;
                }
                int logic = Proto.batteryPercent(b[0], Proto.BATT_LOGIC_MIN, Proto.BATT_LOGIC_MAX);
                int motors = Proto.batteryPercent(b[1], Proto.BATT_MOTORS_MIN, Proto.BATT_MOTORS_MAX);
                showReadings("Logic battery: " + b[0] + " raw (" + logic + "%)"
                        + "\nMotor battery: " + b[1] + " raw (" + motors + "%)");
            }
        });
    }

    private void readTemperature() {
        send("temperature", new Command() {
            public void run(IqbotClient c) throws IOException {
                Integer t = c.readTemperature();
                showReadings(t == null ? "Temperature read failed"
                        : "Arm temperature: " + t + " raw");
            }
        });
    }

    private int ledMask() {
        int m = 0;
        if (cbLeftEar.isChecked())      m |= Proto.LED_LEFT_EAR;
        if (cbLeftYellow.isChecked())   m |= Proto.LED_LEFT_EYE_YELLOW;
        if (cbLeftRed.isChecked())      m |= Proto.LED_LEFT_EYE_RED;
        if (cbLeftGreen.isChecked())    m |= Proto.LED_LEFT_EYE_GREEN;
        if (cbRightEar.isChecked())     m |= Proto.LED_RIGHT_EAR;
        if (cbRightYellow.isChecked())  m |= Proto.LED_RIGHT_EYE_YELLOW;
        if (cbRightRed.isChecked())     m |= Proto.LED_RIGHT_EYE_RED;
        if (cbRightGreen.isChecked())   m |= Proto.LED_RIGHT_EYE_GREEN;
        return m;
    }

    private String headLabel() {
        return "Pan " + panPos + "/" + Proto.HEAD_PAN_MAX
                + "   Tilt " + tiltPos + "/" + Proto.HEAD_TILT_MAX;
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /* ------------------------------------------------------------------ */
    /* small view helpers                                                  */
    /* ------------------------------------------------------------------ */

    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(r, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private void header(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(17f);
        t.setPadding(0, PAD * 2, 0, PAD / 2);
        parent.addView(t);
    }

    private Button button(LinearLayout parent, String text, final Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { action.run(); }
        });
        parent.addView(b, equalWeight());
        return b;
    }

    /** Press to start, release to stop - mirrors keyPressed / keyReleased. */
    private Button holdButton(LinearLayout parent, String text,
                              final Runnable onPress, final Runnable onRelease) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.setPressed(true);
                        onPress.run();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        onRelease.run();
                        return true;
                    default:
                        return false;
                }
            }
        });
        parent.addView(b, equalWeight());
        return b;
    }

    private void spinButton(LinearLayout parent, String text,
                            final boolean clockwise, final int value) {
        button(parent, text, new Runnable() {
            public void run() {
                send("spin", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.spin(clockwise, value);
                    }
                });
            }
        });
    }

    private void msgButton(LinearLayout parent, String text, final int action) {
        button(parent, text, new Runnable() {
            public void run() {
                final int slot = messageSlot;
                send("message", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.message(action, slot);
                    }
                });
            }
        });
    }

    private CheckBox check(LinearLayout parent, String text) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextSize(11f);
        parent.addView(cb, equalWeight());
        return cb;
    }

    private static LinearLayout.LayoutParams equalWeight() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        return p;
    }

    /* ------------------------------------------------------------------ */
    /* video                                                               */
    /* ------------------------------------------------------------------ */

    private android.widget.ImageView videoView;
    private TextView videoStatus;
    private EditText videoFmtInput;
    private EditText videoFpsInput;
    private EditText videoWidthInput;
    private android.graphics.Bitmap videoBitmap;
    private long lastFrameLog;

    private View buildVideoSection(LinearLayout root) {
        header(root, "Camera");

        videoStatus = new TextView(this);
        videoStatus.setText("idle");
        root.addView(videoStatus);

        videoView = new android.widget.ImageView(this);
        videoView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        videoView.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 480);
        root.addView(videoView, vp);

        // The same seven sizes the PC remote offers. The camera clamps
        // anything above 160x120, which is its hardware maximum.
        final String[] sizes = { "64x48", "80x60", "96x72", "112x84",
                                 "128x96", "144x108", "160x120" };
        final int[] widths = { 64, 80, 96, 112, 128, 144, 160 };
        LinearLayout presets = row(root);
        final Spinner resSpinner = new Spinner(this);
        ArrayAdapter<String> ra = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, sizes);
        ra.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        resSpinner.setAdapter(ra);
        resSpinner.setSelection(1);
        presets.addView(resSpinner, equalWeight());
        button(presets, "Apply size", new Runnable() {
            public void run() {
                int i = resSpinner.getSelectedItemPosition();
                if (i < 0 || i >= widths.length) i = 1;
                videoWidthInput.setText(String.valueOf(widths[i]));
                resetFps();
                startVideo();
            }
        });

        TextView advNote = new TextView(this);
        advNote.setText("Advanced: width (multiple of 8, max 160), format, fps");
        advNote.setTextSize(11f);
        advNote.setTextColor(Color.GRAY);
        root.addView(advNote);

        LinearLayout cfg = row(root);
        videoWidthInput = numberField(cfg, "width", "80");
        videoFmtInput = numberField(cfg, "fmt", "0");
        videoFpsInput = numberField(cfg, "fps", "10");

        LinearLayout vrow = row(root);
        button(vrow, "Start video", new Runnable() {
            public void run() { startVideo(); }
        });
        button(vrow, "Stop video", new Runnable() {
            public void run() {
                send("stop video", new Command() {
                    public void run(IqbotClient c) throws IOException { c.stopVideo(); }
                });
            }
        });
        return root;
    }

    private EditText numberField(LinearLayout parent, String hint, String value) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(13f);
        parent.addView(e, equalWeight());
        return e;
    }

    /** Applies a quality preset and (re)starts the stream. */

    private void resetFps() {
        fpsWindowStart = 0;
        fpsCount = 0;
        measuredFps = 0;
    }

    private long fpsWindowStart;
    private int fpsCount;
    private double measuredFps;

    private void startVideo() {
        final int w = parseInt(videoWidthInput.getText().toString(), 80);
        final int fmt = parseInt(videoFmtInput.getText().toString(), 0);
        final int fps = parseInt(videoFpsInput.getText().toString(), 10);
        if ((w & 7) != 0) { toast("Width must be a multiple of 8"); return; }
        send("start video", new Command() {
            public void run(IqbotClient c) throws IOException {
                c.startVideo(w, 16, fmt, fps);
            }
        });
    }

    public void onVideoState(final String state) {
        ui.post(new Runnable() {
            public void run() { videoStatus.setText(state); }
        });
    }

    public void onFrame(int[] argb, final int w, final int h) {
        // argb is reused by the client, so hand the UI thread its own copy.
        final int[] copy = new int[w * h];
        System.arraycopy(argb, 0, copy, 0, Math.min(argb.length, copy.length));
        final long n = client.getFramesSeen();
        ui.post(new Runnable() {
            public void run() {
                if (videoBitmap == null
                        || videoBitmap.getWidth() != w
                        || videoBitmap.getHeight() != h) {
                    videoBitmap = android.graphics.Bitmap.createBitmap(
                            w, h, android.graphics.Bitmap.Config.ARGB_8888);
                }
                videoBitmap.setPixels(copy, 0, w, 0, 0, w, h);
                videoView.setImageBitmap(videoBitmap);
                long now = System.currentTimeMillis();
                fpsCount++;
                if (fpsWindowStart == 0) fpsWindowStart = now;
                long span = now - fpsWindowStart;
                if (span >= 6000) {
                    measuredFps = fpsCount * 1000.0 / span;
                    fpsCount = 0;
                    fpsWindowStart = now;
                }
                String rate = measuredFps > 0
                        ? ("  " + (Math.round(measuredFps * 10) / 10.0) + " fps")
                        : "";
                videoStatus.setText("streaming " + w + "x" + h + "  frame " + n + rate);
            }
        });
        long now = System.currentTimeMillis();
        if (now - lastFrameLog > 2000) {
            lastFrameLog = now;
            log("frame " + n + " (" + w + "x" + h + ")");
        }
    }

    /* ------------------------------------------------------------------ */
    /* arms, tools, chassis lights, hip                                    */
    /* ------------------------------------------------------------------ */

    private static final int ARM_UP = 2;
    private static final int ARM_STOP = 0;
    private static final int ARM_DOWN = 4;
    private static final int HIP_STAND = 4;
    private static final int HIP_SIT = 8;

    /**
     * Arms and body, mapped from the key table in the original Dutch manual:
     *   1 / 4 / 7   left arm up / stop / down
     *   3 / 6 / 9   right arm up / stop / down
     *   2 / 8       robot stands / sits  (BASE.HIP)
     *   5           toggle position lights
     *   long press  toggle left / right tool
     *
     * The arm registers carry motion commands, not positions - only 2 (up),
     * 0 (stop) and 4 (down) mean anything, which is why a slider could not
     * work. ARMS.LIGHTS drives the chassis position lights by the wheels,
     * not anything on the arms; the original source calls it chassisLights.
     */
    private void buildArmsSection(LinearLayout root) {
        header(root, "Arms and body");

        subLabel(root, "Left arm (hold to move)");
        LinearLayout la = row(root);
        armHold(la, "Up", Proto.ARMS_LEFT, ARM_UP);
        armHold(la, "Down", Proto.ARMS_LEFT, ARM_DOWN);

        subLabel(root, "Right arm (hold to move)");
        LinearLayout ra = row(root);
        armHold(ra, "Up", Proto.ARMS_RIGHT, ARM_UP);
        armHold(ra, "Down", Proto.ARMS_RIGHT, ARM_DOWN);

        subLabel(root, "Body");
        LinearLayout body = row(root);
        regButton(body, "Stand up", Proto.MOD_BASE, Proto.BASE_HIP, HIP_STAND);
        regButton(body, "Sit down", Proto.MOD_BASE, Proto.BASE_HIP, HIP_SIT);

        subLabel(root, "Chassis motor (2/9 bit 4)");
        LinearLayout cm = row(root);
        regButton(cm, "Motor on", Proto.MOD_BASE, Proto.BASE_HIP, CHASSIS_MOTOR);
        regButton(cm, "Motor off", Proto.MOD_BASE, Proto.BASE_HIP, 0);

        subLabel(root, "Navigation lights (wheels)");
        LinearLayout lights = row(root);
        regButton(lights, "Lights on", Proto.MOD_ARMS, Proto.ARMS_LIGHTS, NAV_LIGHTS_ON);
        regButton(lights, "Lights off", Proto.MOD_ARMS, Proto.ARMS_LIGHTS, NAV_LIGHTS_OFF);

        subLabel(root, "Tool power (left socket = your light)");
        LinearLayout tools = row(root);
        regButton(tools, "L tool on", Proto.MOD_ARMS, ARMS_LEFT_TOOL_POWER, 255);
        regButton(tools, "L tool off", Proto.MOD_ARMS, ARMS_LEFT_TOOL_POWER, 0);
        LinearLayout tools2 = row(root);
        regButton(tools2, "R tool on", Proto.MOD_ARMS, ARMS_RIGHT_TOOL_POWER, 255);
        regButton(tools2, "R tool off", Proto.MOD_ARMS, ARMS_RIGHT_TOOL_POWER, 0);
    }

    /** Chassis motor enable, bit 4 of 2/9; the low nibble is the direction. */
    private static final int CHASSIS_MOTOR = 16;
    /** 4/3 takes 1 = on and 2 = off, not 255/0. */
    private static final int NAV_LIGHTS_ON = 1;
    private static final int NAV_LIGHTS_OFF = 2;
    /** Tool power: 4/11 and 4/12, 255 = on, 0 = off. Not 4/9 and 4/10. */
    private static final int ARMS_LEFT_TOOL_POWER = 11;
    private static final int ARMS_RIGHT_TOOL_POWER = 12;


    /**
     * Press to move, release to stop - the arm registers are motion commands,
     * so holding simply means "send move now, send stop on release". The
     * explicit Stop button stays as a safety net in case a release event is
     * ever missed (for example if the finger slides off the button).
     */
    private void armHold(LinearLayout parent, String label,
                         final int reg, final int moveValue) {
        holdButton(parent, label,
                new Runnable() {
                    public void run() {
                        send("arm move", new Command() {
                            public void run(IqbotClient c) throws IOException {
                                c.writeRegister(Proto.MOD_ARMS, reg, moveValue);
                            }
                        });
                    }
                },
                new Runnable() {
                    public void run() {
                        send("arm stop", new Command() {
                            public void run(IqbotClient c) throws IOException {
                                c.writeRegister(Proto.MOD_ARMS, reg, ARM_STOP);
                            }
                        });
                    }
                });
    }

    private void subLabel(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13f);
        t.setPadding(0, PAD, 0, 0);
        parent.addView(t);
    }
    /** A button that writes one fixed value to one register. */
    private void regButton(LinearLayout parent, final String label,
                           final int module, final int reg, final int value) {
        button(parent, label, new Runnable() {
            public void run() {
                send(label, new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.writeRegister(module, reg, value);
                    }
                });
            }
        });
    }

    /* ------------------------------------------------------------------ */
    /* register explorer                                                   */
    /* ------------------------------------------------------------------ */

    /**
     * Write or read any register directly. The robot acknowledges every write
     * it accepts, so this is the quickest way to map the values the original
     * software never used: tool drive levels, voice phrase numbers, the arm
     * module's analog inputs and GPIO direction register.
     */




    /* ------------------------------------------------------------------ */
    /* sonar, behaviours, arm light                                        */
    /* ------------------------------------------------------------------ */

    /** module, register, bit - from the Behaviors table in the original jar. */
    private static final int[][] BEHAVIOURS = {
        { Proto.MOD_HEAD,  Proto.HEAD_BASIC_BEHAVIOR,  128 },
        { Proto.MOD_HEAD,  Proto.HEAD_BASIC_BEHAVIOR,  1   },
        { Proto.MOD_VOICE, Proto.VOICE_BASIC_BEHAVIOR, 128 },
        { Proto.MOD_VOICE, Proto.VOICE_BASIC_BEHAVIOR, 64  },
        { Proto.MOD_VOICE, Proto.VOICE_BASIC_BEHAVIOR, 32  },
        { Proto.MOD_VOICE, Proto.VOICE_BASIC_BEHAVIOR, 16  },
        { Proto.MOD_VOICE, Proto.VOICE_BASIC_BEHAVIOR, 2   },
        { Proto.MOD_VOICE, Proto.VOICE_BASIC_BEHAVIOR, 1   },
    };
    private static final String[] BEHAVIOUR_NAMES = {
        "Sound follower", "Touch action",
        "Listen for whistle / clap  (kept at power off)",
        "Voice password  (kept at power off)",
        "Sound output", "Voice recognition", "Send command", "Ears enabled"
    };

    private TextView sonarView;
    private CheckBox[] behaviourBoxes;

    private void buildSensorsSection(LinearLayout root) {
        header(root, "Sonar");
        sonarView = new TextView(this);
        sonarView.setText("not read yet");
        root.addView(sonarView);
        LinearLayout sr = row(root);
        button(sr, "Read sonar", new Runnable() {
            public void run() { readSonar(); }
        });

        header(root, "Sonar power and obstacle avoidance");
        TextView lightNote = new TextView(this);
        lightNote.setText("Register 2/5: bit 1 powers the sonar, bit 0 enables "
                + "avoidance. Avoidance does nothing while the sonar is unpowered, "
                + "and the readings above stay flat.");
        lightNote.setTextSize(11f);
        lightNote.setTextColor(Color.GRAY);
        root.addView(lightNote);
        cbSonarPower = baseBitBox(root, "Sonar power", SONAR_POWER_BIT);
        cbAvoidance = baseBitBox(root, "Obstacle avoidance", AVOIDANCE_BIT);
        LinearLayout sb2 = row(root);
        button(sb2, "Read sonar settings", new Runnable() {
            public void run() { readBaseBehaviour(); }
        });

        header(root, "Behaviours");
        behaviourBoxes = new CheckBox[BEHAVIOURS.length];
        for (int i = 0; i < BEHAVIOURS.length; i++) {
            final int idx = i;
            final CheckBox cb = new CheckBox(this);
            cb.setText(BEHAVIOUR_NAMES[i]);
            cb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { setBehaviour(idx, cb.isChecked()); }
            });
            behaviourBoxes[i] = cb;
            root.addView(cb);
        }
        LinearLayout br = row(root);
        button(br, "Read behaviours", new Runnable() {
            public void run() { readBehaviours(); }
        });

    }

    /** Bits of BASE.BASIC_BEHAVIOR (2/5), as the PC remote drives them. */
    private static final int AVOIDANCE_BIT = 1;
    private static final int SONAR_POWER_BIT = 2;

    private CheckBox cbSonarPower, cbAvoidance;

    /**
     * A checkbox over one bit of 2/5. The robot keeps the whole byte, so each
     * change is a read, one bit changed, and a write back - the same thing the
     * PC remote does with its own cached copy, but without assuming the cache
     * is still right after the robot has been power-cycled.
     */
    private CheckBox baseBitBox(LinearLayout parent, final String label, final int bitValue) {
        final CheckBox cb = new CheckBox(this);
        cb.setText(label);
        cb.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final boolean on = cb.isChecked();
                send(label, new Command() {
                    public void run(IqbotClient c) throws IOException {
                        int[] r = c.readRegister(Proto.MOD_BASE, Proto.BASE_BASIC_BEHAVIOR, 1);
                        int cur = (r == null) ? 0 : r[0];
                        int next = (on ? (cur | bitValue) : (cur & ~bitValue)) & 0xFF;
                        c.writeRegister(Proto.MOD_BASE, Proto.BASE_BASIC_BEHAVIOR, next);
                        setBaseBehaviour(next, label + (on ? " on" : " off"));
                    }
                });
            }
        });
        parent.addView(cb);
        return cb;
    }

    /**
     * Register 3/1 is one id space: numbers start at 1, phrases at 66, sounds
     * at 206. The field holds an index within one of those ranges and this
     * adds the offset for the range the button belongs to.
     */

    private void readSonar() {
        send("sonar", new Command() {
            public void run(IqbotClient c) throws IOException {
                int[] l = c.readRegister(Proto.MOD_BASE, Proto.BASE_ULTRASOUND1, 1);
                int[] m = c.readRegister(Proto.MOD_BASE, Proto.BASE_ULTRASOUND2, 1);
                int[] r = c.readRegister(Proto.MOD_BASE, Proto.BASE_ULTRASOUND3, 1);
                setSonar("left "   + (l == null ? "-" : String.valueOf(l[0]))
                       + "   centre " + (m == null ? "-" : String.valueOf(m[0]))
                       + "   right "  + (r == null ? "-" : String.valueOf(r[0])));
            }
        });
    }

    private void setSonar(final String s) {
        ui.post(new Runnable() {
            public void run() { sonarView.setText(s); }
        });
    }

    private void readBehaviours() {
        send("behaviours", new Command() {
            public void run(IqbotClient c) throws IOException {
                for (int i = 0; i < BEHAVIOURS.length; i++) {
                    int[] v = c.readRegister(BEHAVIOURS[i][0], BEHAVIOURS[i][1], 1);
                    if (v == null) continue;
                    final int idx = i;
                    final boolean on = (v[0] & BEHAVIOURS[i][2]) != 0;
                    ui.post(new Runnable() {
                        public void run() { behaviourBoxes[idx].setChecked(on); }
                    });
                }
            }
        });
    }

    /** Read-modify-write of one bit, exactly as Behaviors.set did. */
    private void setBehaviour(final int idx, final boolean on) {
        send(BEHAVIOUR_NAMES[idx], new Command() {
            public void run(IqbotClient c) throws IOException {
                int mod = BEHAVIOURS[idx][0], reg = BEHAVIOURS[idx][1], bit = BEHAVIOURS[idx][2];
                int[] v = c.readRegister(mod, reg, 1);
                int cur = (v == null) ? 0 : v[0];
                int next = on ? (cur | bit) : (cur & ~bit);
                c.writeRegister(mod, reg, next & 0xFF);
            }
        });
    }


    private void readBaseBehaviour() {
        send("base behaviour", new Command() {
            public void run(IqbotClient c) throws IOException {
                int[] v = c.readRegister(Proto.MOD_BASE, Proto.BASE_BASIC_BEHAVIOR, 1);
                if (v == null) { setBaseBehaviour(-1, "read failed"); return; }
                setBaseBehaviour(v[0], "read");
            }
        });
    }

    private void setBaseBehaviour(final int value, final String what) {
        ui.post(new Runnable() {
            public void run() {
                if (value < 0) { log(what); return; }
                StringBuilder b = new StringBuilder();
                for (int i = 7; i >= 0; i--) b.append(((value >> i) & 1));
                log(what + ":  2/5 = " + value + "   bits " + b);
                if (cbSonarPower != null) cbSonarPower.setChecked((value & SONAR_POWER_BIT) != 0);
                if (cbAvoidance != null) cbAvoidance.setChecked((value & AVOIDANCE_BIT) != 0);
            }
        });
    }

    /* ------------------------------------------------------------------ */
    /* voice: the robot's own phrase and sound banks                       */
    /* ------------------------------------------------------------------ */

    private Spinner phraseSpinner, soundSpinner;
    private EditText sayNumberField;

    private void buildVoicePickers(LinearLayout root) {
        subLabel(root, "Talk");
        phraseSpinner = new Spinner(this);
        ArrayAdapter<String> pa = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, Phrases.PHRASES);
        pa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        phraseSpinner.setAdapter(pa);
        root.addView(phraseSpinner);
        button(row(root), "Say phrase", new Runnable() {
            public void run() {
                final int i = phraseSpinner.getSelectedItemPosition();
                if (i <= 0) { toast("Pick a phrase first"); return; }
                send("phrase", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.sayPhrase(Phrases.PHRASE_BASE + i);
                    }
                });
            }
        });

        subLabel(root, "Sound");
        soundSpinner = new Spinner(this);
        ArrayAdapter<String> sa = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, Phrases.SOUNDS);
        sa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        soundSpinner.setAdapter(sa);
        root.addView(soundSpinner);
        button(row(root), "Make sound", new Runnable() {
            public void run() {
                final int i = soundSpinner.getSelectedItemPosition();
                if (i <= 0) { toast("Pick a sound first"); return; }
                send("sound", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.sayPhrase(Phrases.SOUND_BASE + i);
                    }
                });
            }
        });

        subLabel(root, "Count");
        LinearLayout numRow = row(root);
        sayNumberField = numberField(numRow, "number", "1");
        button(numRow, "Say number", new Runnable() {
            public void run() {
                final int n = parseInt(sayNumberField.getText().toString(), -1);
                if (n < 0 || n > 64) { toast("Numbers 0 to 64"); return; }
                send("say number", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.sayPhrase(n + 1);
                    }
                });
            }
        });
    }

    /* ------------------------------------------------------------------ */
    /* drive: the turns and measured moves the PC remote has               */
    /* ------------------------------------------------------------------ */

    private void buildDriveExtras(LinearLayout root) {
        subLabel(root, "Measured move (50 cm)");
        LinearLayout inch = row(root);
        button(inch, "50 cm fwd", new Runnable() {
            public void run() {
                final int v = 16 + speed;
                send("50cm forward", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.writeRegister(Proto.MOD_BASE, Proto.BASE_FORWARD, v);
                    }
                });
            }
        });
        button(inch, "50 cm back", new Runnable() {
            public void run() {
                final int v = 16 + speed;
                send("50cm backward", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.writeRegister(Proto.MOD_BASE, Proto.BASE_BACKWARD, v);
                    }
                });
            }
        });
    }

    /* ------------------------------------------------------------------ */
    /* camera: the settings the PC remote exposes, all in module 0         */
    /* ------------------------------------------------------------------ */

    private int cameraAutoState = 1;

    private void buildCameraExtras(LinearLayout root) {
        subLabel(root, "Camera settings");
        LinearLayout r1 = row(root);
        button(r1, "Take photo", new Runnable() {
            public void run() {
                send("take photo", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.writeRegister(0, 3, 1);
                    }
                });
            }
        });

        final CheckBox track = new CheckBox(this);
        track.setText("Sight tracking");
        track.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final int on = track.isChecked() ? 1 : 0;
                send("sight tracking", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.writeRegister(0, 1, on);
                    }
                });
            }
        });
        root.addView(track);

        cameraAutoBox(root, "Auto exposure", 1, true);
        cameraAutoBox(root, "Auto white balance", 2, false);
    }

    /** Register 0/8 is a two-bit field: 1 auto exposure, 2 auto white balance. */
    private void cameraAutoBox(LinearLayout parent, String label,
                               final int bit, boolean initiallyOn) {
        final CheckBox cb = new CheckBox(this);
        cb.setText(label);
        cb.setChecked(initiallyOn);
        cb.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                cameraAutoState = cb.isChecked()
                        ? (cameraAutoState | bit) : (cameraAutoState & ~bit);
                final int state = cameraAutoState & 3;
                send("camera auto", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.writeRegister(0, 8, state);
                    }
                });
            }
        });
        parent.addView(cb);
    }

    /* ------------------------------------------------------------------ */
    /* LCD: take control of the chest display and write two rows           */
    /* ------------------------------------------------------------------ */

    private EditText lcdTop, lcdBottom;

    private void buildLcdSection(LinearLayout root) {
        header(root, "LCD");
        TextView note = new TextView(this);
        note.setText("Take control before sending text, and give it back when "
                + "you are done or the robot cannot write to its own display.");
        note.setTextSize(11f);
        note.setTextColor(Color.GRAY);
        root.addView(note);

        LinearLayout ctl = row(root);
        regButton(ctl, "Take control", Proto.MOD_MOTHERBOARD, Proto.MB_LCD_CONTROL, 16);
        regButton(ctl, "Give back", Proto.MOD_MOTHERBOARD, Proto.MB_LCD_CONTROL, 1);

        lcdTop = new EditText(this);
        lcdTop.setHint("top row, 16 characters");
        lcdTop.setSingleLine(true);
        root.addView(lcdTop);

        lcdBottom = new EditText(this);
        lcdBottom.setHint("bottom row, 16 characters");
        lcdBottom.setSingleLine(true);
        root.addView(lcdBottom);

        button(row(root), "Send text", new Runnable() {
            public void run() { sendLcdText(); }
        });
    }

    /**
     * The display takes raw byte runs rather than register writes: a short
     * header, then exactly 16 characters for the row. Both rows go out
     * together and a write to the control register makes them appear.
     */
    private void sendLcdText() {
        final byte[] top = pad16(lcdTop.getText().toString());
        final byte[] bottom = pad16(lcdBottom.getText().toString());
        send("lcd text", new Command() {
            public void run(IqbotClient c) throws IOException {
                c.sendRaw(new byte[] { 35, 2, 43, 17, 11 });
                c.sendRaw(top);
                c.sendRaw(new byte[] { 43, 17, 12 });
                c.sendRaw(bottom);
                try { Thread.sleep(20); } catch (InterruptedException ignored) { }
                c.writeRegister(Proto.MOD_MOTHERBOARD, Proto.MB_LCD_CONTROL, 17);
            }
        });
    }

    /** The row is always 16 characters; short text is padded with spaces. */
    private static byte[] pad16(String s) {
        if (s.length() > 16) s = s.substring(0, 16);
        StringBuilder b = new StringBuilder(s);
        while (b.length() < 16) b.append(' ');
        byte[] out = new byte[16];
        for (int i = 0; i < 16; i++) {
            char ch = b.charAt(i);
            out[i] = (byte) (ch > 127 ? '?' : ch);
        }
        return out;
    }

    /* ------------------------------------------------------------------ */
    /* on-board programs, and the two power commands                       */
    /* ------------------------------------------------------------------ */

    private EditText programField;

    private void buildProgramsSection(LinearLayout root) {
        header(root, "Programs");
        TextView note = new TextView(this);
        note.setText("Runs a program already stored on the robot. Compile first "
                + "after uploading a new one.");
        note.setTextSize(11f);
        note.setTextColor(Color.GRAY);
        root.addView(note);

        LinearLayout pr = row(root);
        programField = numberField(pr, "program", "1");
        button(pr, "Select", new Runnable() {
            public void run() {
                final int n = parseInt(programField.getText().toString(), -1);
                if (n < 0 || n > 255) { toast("Program 0 to 255"); return; }
                send("select program", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.writeRegister(0, 4, n);
                    }
                });
            }
        });

        LinearLayout pa = row(root);
        regButton(pa, "Compile", 0, 2, 2);
        regButton(pa, "Run", 0, 2, 1);
        regButton(pa, "Stop", 0, 2, 0);
    }

    private void buildSystemSection(LinearLayout root) {
        header(root, "Power");
        LinearLayout sys = row(root);
        regButton(sys, "Sleep", Proto.MOD_HEAD, Proto.HEAD_SLEEP, Proto.HEAD_POWER_STANDBY);
        regButton(sys, "Reset", 0, Proto.MB_POWER_MODE, Proto.HEAD_POWER_RESET);
    }

    /* ------------------------------------------------------------------ */
    /* head and LED extras that the PC remote has                          */
    /* ------------------------------------------------------------------ */

    private void buildHeadExtras(LinearLayout root, final TextView headPos) {
        button(row(root), "Centre head", new Runnable() {
            public void run() {
                panPos = Proto.HEAD_PAN_MAX / 2;
                tiltPos = Proto.HEAD_TILT_MAX / 2;
                headPos.setText(headLabel());
                send("centre head", new Command() {
                    public void run(IqbotClient c) throws IOException {
                        c.headPan(false, Proto.HEAD_PAN_MAX / 2);
                        c.headTilt(true, Proto.HEAD_TILT_MAX / 2);
                    }
                });
            }
        });
    }

    private void buildLedExtras(LinearLayout root) {
        LinearLayout all = row(root);
        regButton(all, "All on", Proto.MOD_HEAD, Proto.HEAD_LED_ON, 255);
        regButton(all, "All off", Proto.MOD_HEAD, Proto.HEAD_LED_OFF, 255);
        regButton(all, "Stop blink", Proto.MOD_HEAD, Proto.HEAD_LED_BLINK, 0);
    }

    /* ------------------------------------------------------------------ */
    /* the robot's own disk                                                */
    /* ------------------------------------------------------------------ */

    private TextView dirView;
    private EditText slotField;

    private void buildFilesSection(LinearLayout root) {
        header(root, "Programs on the robot");

        TextView note = new TextView(this);
        note.setText("Programs live in /mnt/disk/programs on the robot. Upload "
                + "refuses a slot that is already taken - use Replace to "
                + "overwrite one deliberately. Replace, Restore and Clear copy "
                + "the slot to the phone first, and each needs two taps.");
        note.setTextSize(11f);
        note.setTextColor(Color.GRAY);
        root.addView(note);

        dirView = new TextView(this);
        dirView.setText("not listed yet");
        dirView.setTextSize(13f);
        root.addView(dirView);

        LinearLayout lr = row(root);
        button(lr, "List programs", new Runnable() {
            public void run() { listPrograms(); }
        });

        subLabel(root, "Upload the patrol program ("
                + PatrolProgram.source().length + " bytes)");
        LinearLayout ur = row(root);
        slotField = numberField(ur, "slot", "3");
        button(ur, "Upload", new Runnable() {
            public void run() { uploadPatrol(); }
        });

        buildBackupSection(root);
    }

    private void listPrograms() {
        setDir("reading...");
        send("list programs", new Command() {
            public void run(IqbotClient c) throws IOException {
                java.util.List<String> names = c.listDirectory(Proto.PROGRAM_DIR);
                if (names == null) {
                    setDir("the robot would not open the programs directory");
                    return;
                }
                if (names.isEmpty()) {
                    setDir("the programs directory is empty");
                    return;
                }
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < names.size(); i++) {
                    if (i > 0) b.append("\n");
                    b.append(names.get(i));
                }
                setDir(b.toString());
            }
        });
    }

    private void uploadPatrol() {
        final int slot = parseInt(slotField.getText().toString(), -1);
        if (slot < 1 || slot > 10) {
            toast("Program slots run from 1 to 10");
            return;
        }
        setDir("uploading to slot " + slot + "...");
        send("upload program", new Command() {
            public void run(IqbotClient c) throws IOException {
                String problem = c.uploadProgram(slot, PatrolProgram.source());
                if (problem != null) {
                    setDir("Not uploaded: " + problem);
                    log("upload refused: " + problem);
                    return;
                }
                setDir("Uploaded to slot " + slot + ". Select " + slot
                        + " above, then Compile, then Run.");
                log("patrol program written to slot " + slot);
            }
        });
    }

    private void setDir(final String s) {
        ui.post(new Runnable() {
            public void run() { dirView.setText(s); }
        });
    }

    /* ------------------------------------------------------------------ */
    /* backup, restore, replace and clear                                  */
    /*                                                                     */
    /* Everything destructive takes a backup to the phone first and gives  */
    /* up if that backup cannot be written, and everything destructive     */
    /* needs two taps.                                                     */
    /* ------------------------------------------------------------------ */

    private String armedAction;
    private long armedAt;

    /** First tap arms, second tap within 15 seconds goes ahead. */
    private boolean confirmed(String action, String warning) {
        long now = System.currentTimeMillis();
        if (action.equals(armedAction) && now - armedAt < 15000) {
            armedAction = null;
            return true;
        }
        armedAction = action;
        armedAt = now;
        setDir(warning + "\n\nTap the same button again within 15 seconds to confirm.");
        return false;
    }

    private java.io.File backupDir() {
        java.io.File d = new java.io.File(getExternalFilesDir(null), "backups");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private java.io.File newestBackup(int slot) {
        java.io.File[] all = backupDir().listFiles();
        if (all == null) return null;
        String prefix = "program" + slot + "-";
        java.io.File best = null;
        for (int i = 0; i < all.length; i++) {
            if (!all[i].getName().startsWith(prefix)) continue;
            // An empty backup is never worth restoring, and one can be left
            // behind by backing up a slot that was already cleared.
            if (all[i].length() == 0) continue;
            if (best == null || all[i].lastModified() > best.lastModified()) best = all[i];
        }
        return best;
    }

    /**
     * Copies a slot to the phone. Returns the file written, or null if the
     * robot has nothing there. Throws if the copy itself fails, so callers
     * can treat that as "do not proceed".
     */
    private java.io.File backupSlot(IqbotClient c, int slot) throws IOException {
        byte[] data = c.downloadFile(Proto.programPath(slot));
        if (data == null) return null;
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                java.util.Locale.UK).format(new java.util.Date());
        java.io.File f = new java.io.File(backupDir(), "program" + slot + "-" + stamp + ".c");
        java.io.FileOutputStream os = new java.io.FileOutputStream(f);
        try {
            os.write(data);
        } finally {
            os.close();
        }
        return f;
    }

    private void buildBackupSection(LinearLayout root) {
        subLabel(root, "Backup and restore");
        TextView note = new TextView(this);
        note.setText("Copies go to Android/data/nl.iqbot.control/files/backups on "
                + "the phone, reachable over USB. Replace and Clear back the slot "
                + "up first and stop if that fails. Clear empties the file rather "
                + "than removing it: the protocol has no delete.");
        note.setTextSize(11f);
        note.setTextColor(Color.GRAY);
        root.addView(note);

        LinearLayout br = row(root);
        button(br, "Backup", new Runnable() {
            public void run() { backupOnly(); }
        });
        button(br, "Restore", new Runnable() {
            public void run() { restoreSlot(); }
        });

        LinearLayout dr = row(root);
        button(dr, "Replace", new Runnable() {
            public void run() { replaceSlot(); }
        });
        button(dr, "Clear", new Runnable() {
            public void run() { clearSlot(); }
        });
    }

    private int slotOrComplain() {
        int slot = parseInt(slotField.getText().toString(), -1);
        if (slot < 1 || slot > 10) {
            toast("Program slots run from 1 to 10");
            return -1;
        }
        return slot;
    }

    private void backupOnly() {
        final int slot = slotOrComplain();
        if (slot < 0) return;
        setDir("copying slot " + slot + " to the phone...");
        send("backup", new Command() {
            public void run(IqbotClient c) throws IOException {
                java.io.File f = backupSlot(c, slot);
                if (f == null) {
                    setDir("Slot " + slot + " has nothing to back up.");
                    return;
                }
                setDir("Saved " + f.length() + " bytes to\n" + f.getName());
                log("backed up slot " + slot + " to " + f.getAbsolutePath());
            }
        });
    }

    private void restoreSlot() {
        final int slot = slotOrComplain();
        if (slot < 0) return;
        final java.io.File f = newestBackup(slot);
        if (f == null) {
            setDir("No backup on the phone for slot " + slot + ".");
            return;
        }
        if (!confirmed("restore" + slot,
                "Restore " + f.getName() + " into slot " + slot
                        + "? Whatever is in that slot now will be replaced.")) {
            return;
        }
        setDir("restoring " + f.getName() + "...");
        send("restore", new Command() {
            public void run(IqbotClient c) throws IOException {
                byte[] data = readLocal(f);
                java.io.File safety = backupSlot(c, slot);
                String problem = c.uploadProgram(slot, data, true);
                if (problem != null) {
                    setDir("Not restored: " + problem);
                    return;
                }
                setDir("Restored " + data.length + " bytes into slot " + slot
                        + (safety == null ? "" : "\nPrevious contents saved as "
                                + safety.getName())
                        + "\nSelect " + slot + ", then Compile, then Run.");
            }
        });
    }

    private void replaceSlot() {
        final int slot = slotOrComplain();
        if (slot < 0) return;
        if (!confirmed("replace" + slot,
                "Overwrite slot " + slot + " with the patrol program? The current "
                        + "contents are copied to the phone first.")) {
            return;
        }
        setDir("replacing slot " + slot + "...");
        send("replace", new Command() {
            public void run(IqbotClient c) throws IOException {
                java.io.File safety = backupSlot(c, slot);
                String problem = c.uploadProgram(slot, PatrolProgram.source(), true);
                if (problem != null) {
                    setDir("Not replaced: " + problem);
                    return;
                }
                setDir("Slot " + slot + " now holds the patrol program."
                        + (safety == null ? "" : "\nOld contents saved as "
                                + safety.getName()));
            }
        });
    }

    private void clearSlot() {
        final int slot = slotOrComplain();
        if (slot < 0) return;
        if (!confirmed("clear" + slot,
                "Empty slot " + slot + "? The source and its compiled binary are "
                        + "both set to zero bytes. A copy is saved to the phone "
                        + "first, so it can be restored.")) {
            return;
        }
        setDir("emptying slot " + slot + "...");
        send("clear", new Command() {
            public void run(IqbotClient c) throws IOException {
                java.io.File safety = backupSlot(c, slot);
                if (safety == null) {
                    setDir("Slot " + slot + " looks empty already. Nothing done.");
                    return;
                }
                if (safety.length() == 0) {
                    setDir("Slot " + slot + " is already empty. Nothing done.");
                    return;
                }
                String problem = c.clearProgram(slot);
                if (problem != null) {
                    setDir("Not cleared: " + problem
                            + "\nYour copy is safe as " + safety.getName());
                    return;
                }
                setDir("Slot " + slot + " emptied. Saved as " + safety.getName()
                        + " on the phone, restore it with Restore.");
                log("cleared slot " + slot + ", backup " + safety.getAbsolutePath());
            }
        });
    }

    private static byte[] readLocal(java.io.File f) throws IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            byte[] out = new byte[(int) f.length()];
            int off = 0;
            while (off < out.length) {
                int n = in.read(out, off, out.length - off);
                if (n < 0) break;
                off += n;
            }
            return out;
        } finally {
            in.close();
        }
    }
}
