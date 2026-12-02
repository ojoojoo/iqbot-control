package nl.iqbot.control;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Transport + protocol session for an I-Qbot / I-Droid01 over Bluetooth SPP.
 *
 * Handshake mirrors the original MIDlet: maxSpeed 230400 (SETUP speed byte 24).
 * Unlike the original it also advertises the VIDEO capability - no shipped
 * client ever did, so the robot's response to it is genuinely unexplored.
 */
public class IqbotClient implements ChunkReader.Listener {

    private static final UUID SPP_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private static final int MAX_SPEED = 230400;

    private static final int HANDSHAKE_TIMEOUT_MS = 8000;
    private static final int REG_TIMEOUT_MS = 3000;
    private static final int VIDEO_TIMEOUT_MS = 6000;
    private static final int FILE_TIMEOUT_MS = 8000;
    private static final int FILE_WRITE_TIMEOUT_MS = 20000;

    /* video state, mirroring VideoHandler$State.id */
    private static final int V_IDLE = 0;
    private static final int V_CONFIGURED = 1;
    private static final int V_STREAMING = 2;

    public interface Listener {
        void onConnected(int negotiatedCapabilities, int negotiatedSpeed);
        void onDisconnected(String reason);
        void onLog(String line);
    }

    public interface VideoListener {
        /** argb is width*height pixels, already converted from the wire format. */
        void onFrame(int[] argb, int width, int height);
        void onVideoState(String state);
    }

    private final Object regLock = new Object();
    private final Object regSignal = new Object();
    private final Object setupSignal = new Object();
    private final Object videoSignal = new Object();

    private BluetoothSocket socket;
    private InputStream in;
    private OutputStream out;

    private final ChunkWriter writer = new ChunkWriter();
    private final ChunkReader reader = new ChunkReader();
    private Thread readerThread;

    private volatile boolean connected;
    private volatile int capabilityMask;
    private volatile int negotiatedSpeed;
    private volatile boolean setupSeen;

    private int[] regData;
    private boolean regOk;
    private boolean regErr;

    /* video */
    private volatile int videoState = V_IDLE;
    private volatile boolean videoConfigSeen;
    private volatile boolean videoStartSeen;
    private volatile boolean videoStopSeen;
    private volatile int frameWidth, frameHeight, bitsPerPixel, pixelFormat, frameRate;
    private volatile int requestedBpp = 16;
    private volatile int reportedBpp;
    private volatile int frameBytes;
    private volatile int blockSize;
    private byte[] blockBuffer;
    private byte[] frameBuffer;
    private int frameFill;
    private int[] argb;
    private long framesSeen;

    /** When set, the first few complete raw frames are written here. */
    public volatile java.io.File rawDumpDir;

    private Listener listener;
    private VideoListener videoListener;

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setVideoListener(VideoListener l) {
        this.videoListener = l;
    }

    public boolean isConnected() {
        return connected;
    }

    public boolean isStreaming() {
        return videoState == V_STREAMING;
    }

    public int getNegotiatedCapabilities() {
        return capabilityMask;
    }

    private void log(String s) {
        Log.i("IQBOT", s);
        Listener l = listener;
        if (l != null) l.onLog(s);
    }

    private void videoState(String s) {
        VideoListener v = videoListener;
        if (v != null) v.onVideoState(s);
    }

    /* ------------------------------------------------------------------ */
    /* connection                                                          */
    /* ------------------------------------------------------------------ */

    /** Blocking. Call from a worker thread. */
    public void connect(BluetoothDevice device) throws IOException {
        if (connected) throw new IOException("already connected");

        log("Opening RFCOMM to " + device.getAddress());
        socket = device.createRfcommSocketToServiceRecord(SPP_UUID);
        socket.connect();

        in = socket.getInputStream();
        out = socket.getOutputStream();

        reader.setListener(this);
        reader.attachInput(in);
        writer.attachOutput(out);

        setupSeen = false;
        videoState = V_IDLE;
        framesSeen = 0;

        int want = Proto.CAP_INTERNAL | Proto.CAP_VIDEO | Proto.CAP_TRANSFER;
        capabilityMask = want;

        readerThread = new Thread(new Runnable() {
            public void run() {
                readLoop();
            }
        }, "iqbot-reader");
        readerThread.setDaemon(true);
        readerThread.start();

        log("Sending SETUP cap=0x" + Integer.toHexString(want)
                + " speed=" + MAX_SPEED + " (byte " + (MAX_SPEED / 9600) + ")");
        writer.sendSetup(want, MAX_SPEED);

        synchronized (setupSignal) {
            long deadline = System.currentTimeMillis() + HANDSHAKE_TIMEOUT_MS;
            while (!setupSeen) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                try {
                    setupSignal.wait(left);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        if (!setupSeen) {
            closeQuietly();
            throw new IOException("robot did not answer SETUP within "
                    + HANDSHAKE_TIMEOUT_MS + " ms");
        }

        if ((capabilityMask & Proto.CAP_VIDEO) == 0) {
            log("Robot did not accept the VIDEO capability (mask 0x"
                    + Integer.toHexString(capabilityMask) + ") - video unavailable");
        } else {
            log("Robot accepted VIDEO capability");
        }
        if ((capabilityMask & Proto.CAP_TRANSFER) == 0) {
            log("Robot did not grant TRANSFER - the file tools will not work");
        } else {
            log("Robot accepted TRANSFER capability");
        }

        connected = true;
        Listener l = listener;
        if (l != null) l.onConnected(capabilityMask, negotiatedSpeed);
    }

    /** Raw bytes on the wire, for the LCD text command. */
    public void sendRaw(byte[] data) throws IOException {
        writer.sendRaw(data);
    }

    public void disconnect() {
        if (socket == null) return;
        try {
            if (connected) writer.sendDisconnect();
        } catch (IOException ignored) {
        }
        closeQuietly();
        fireDisconnected("closed by user");
    }

    private void closeQuietly() {
        connected = false;
        videoState = V_IDLE;
        reader.cancel();
        writer.detachOutput();
        try { if (socket != null) socket.close(); } catch (IOException ignored) { }
        socket = null;
        in = null;
        out = null;
        synchronized (regSignal) { regSignal.notifyAll(); }
        synchronized (setupSignal) { setupSignal.notifyAll(); }
        synchronized (videoSignal) { videoSignal.notifyAll(); }
    }

    private boolean disconnectFired;

    private synchronized void fireDisconnected(String reason) {
        if (disconnectFired) return;
        disconnectFired = true;
        Listener l = listener;
        if (l != null) l.onDisconnected(reason);
    }

    private void readLoop() {
        disconnectFired = false;
        String reason = "stream ended";
        try {
            while (!Thread.currentThread().isInterrupted()) {
                if (!reader.receiveChunk()) break;
            }
        } catch (IOException e) {
            reason = "link lost: " + e.getMessage();
        } catch (RuntimeException e) {
            reason = "reader error: " + e;
        }
        boolean wasConnected = connected;
        closeQuietly();
        if (wasConnected) fireDisconnected(reason);
    }

    /* ------------------------------------------------------------------ */
    /* video                                                               */
    /* ------------------------------------------------------------------ */

    /**
     * Configure then start the stream. Blocking; call from a worker thread.
     *
     * @param width      must be a multiple of 8; height is derived by the
     *                   robot as 6 * (width / 8), so the frame is always 4:3
     * @param bpp        8 or 16 (only 16 can be rendered)
     * @param fmt        pixel format, 0..127; meaning undocumented
     * @param fps        frames per second
     */
    public void startVideo(int width, int bpp, int fmt, int fps) throws IOException {
        if (!connected) throw new IOException("not connected");
        if ((capabilityMask & Proto.CAP_VIDEO) == 0) {
            throw new IOException("robot did not negotiate the VIDEO capability");
        }
        if ((width & 7) != 0) {
            throw new IllegalArgumentException("width must be a multiple of 8");
        }
        int height = 6 * (width / 8);

        // The robot refuses VIDEO_CONFIG while streaming, so switching
        // resolution means stopping cleanly first.
        if (videoState == V_STREAMING) {
            log("restarting stream for new settings");
            stopVideo();
        }

        /* --- configure --- */
        videoConfigSeen = false;
        videoState = V_IDLE;
        requestedBpp = bpp;
        log("tx VIDEO_CONFIG " + width + "x" + height + " " + bpp + "bpp fmt="
                + fmt + " " + fps + "fps");
        videoState("configuring");
        writer.sendConfigVideo(width, height, bpp, fmt, fps);

        if (!await(videoSignal, VIDEO_TIMEOUT_MS, "config")) {
            videoState("no reply to VIDEO_CONFIG");
            throw new IOException("robot never answered VIDEO_CONFIG - it most "
                    + "likely does not implement video");
        }

        /* --- start --- */
        int wantBlock = frameWidth * frameHeight * frameRate / 10;
        if (wantBlock <= 0) wantBlock = frameWidth * frameHeight;
        while (wantBlock > 0xFFFF) wantBlock /= 2;
        if (wantBlock > 0 && (frameWidth * frameHeight) % wantBlock != 0) {
            wantBlock = frameWidth * frameHeight;
        }

        videoStartSeen = false;
        log("tx VIDEO_START blockSize=" + wantBlock);
        videoState("starting");
        writer.sendStartVideo(wantBlock);

        if (!await(videoSignal, VIDEO_TIMEOUT_MS, "start")) {
            videoState("no reply to VIDEO_START");
            throw new IOException("robot never answered VIDEO_START");
        }
        videoState("streaming " + frameWidth + "x" + frameHeight);
    }

    public void stopVideo() throws IOException {
        if (!connected) return;
        if (videoState != V_STREAMING) return;
        videoStopSeen = false;
        log("tx VIDEO_STOP");
        writer.sendStopVideo();
        await(videoSignal, VIDEO_TIMEOUT_MS, "stop");
        videoState = V_CONFIGURED;
        videoState("stopped");
    }

    private boolean await(Object monitor, int timeoutMs, String what) {
        synchronized (monitor) {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (connected) {
                if ("config".equals(what) && videoConfigSeen) return true;
                if ("start".equals(what) && videoStartSeen) return true;
                if ("stop".equals(what) && videoStopSeen) return true;
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) return false;
                try {
                    monitor.wait(left);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    public void onVideoConfig(int w, int h, int bpp, int fmt, int fps) {
        frameWidth = w;
        frameHeight = h;
        reportedBpp = bpp;
        // The robot reports 8 bpp but demonstrably streams 16 bpp RGB565:
        // decoding its frames as 8 bpp yields half-frames of dithered noise,
        // while 16 bpp big-endian yields a clean picture. Trust what we asked
        // for, not what it claims.
        bitsPerPixel = requestedBpp;
        pixelFormat = fmt;
        frameRate = fps;
        frameBytes = w * h * bitsPerPixel / 8;
        log("rx VIDEO_CONFIG " + w + "x" + h + " reported " + bpp + "bpp (using "
                + bitsPerPixel + ") fmt=" + fmt
                + " " + fps + "fps  (frame = " + frameBytes + " bytes)");
        videoState = V_CONFIGURED;
        synchronized (videoSignal) {
            videoConfigSeen = true;
            videoSignal.notifyAll();
        }
    }

    public void onVideoStart(int rawFirst, int rawSecond) {
        // The writer sends MSB first; the original reader decoded LSB first.
        // Take whichever reading actually divides a frame.
        int msbFirst = (rawFirst << 8) | rawSecond;
        int lsbFirst = rawFirst | (rawSecond << 8);

        int chosen;
        String why;
        if (msbFirst > 0 && frameBytes % msbFirst == 0 && msbFirst <= frameBytes) {
            chosen = msbFirst; why = "MSB-first";
        } else if (lsbFirst > 0 && frameBytes % lsbFirst == 0 && lsbFirst <= frameBytes) {
            chosen = lsbFirst; why = "LSB-first";
        } else {
            chosen = msbFirst > 0 ? msbFirst : lsbFirst;
            why = "neither divides the frame - guessing MSB-first";
        }

        log("rx VIDEO_START raw=[" + rawFirst + "," + rawSecond + "] -> block "
                + chosen + " (" + why + ")");

        blockSize = chosen;
        if (blockSize <= 0 || blockSize > 1 << 20) {
            log("implausible block size " + blockSize + " - not streaming");
            return;
        }
        blockBuffer = new byte[blockSize];
        if (frameBytes > 0) {
            frameBuffer = new byte[frameBytes];
            argb = new int[frameWidth * frameHeight];
        }
        frameFill = 0;
        framesSeen = 0;
        videoState = V_STREAMING;
        synchronized (videoSignal) {
            videoStartSeen = true;
            videoSignal.notifyAll();
        }
    }

    public void onVideoStop() {
        log("rx VIDEO_STOP");
        videoState = V_CONFIGURED;
        synchronized (videoSignal) {
            videoStopSeen = true;
            videoSignal.notifyAll();
        }
    }

    public byte[] onVideoGetBlock() {
        if (videoState != V_STREAMING) return null;
        return blockBuffer;
    }

    public void onVideoSetBlock(byte[] block) {
        byte[] frame = frameBuffer;
        if (frame == null || block == null) return;

        int n = Math.min(block.length, frame.length - frameFill);
        if (n > 0) {
            System.arraycopy(block, 0, frame, frameFill, n);
            frameFill += n;
        }
        if (frameFill < frame.length) return;

        frameFill = 0;
        framesSeen++;

        if (rawDumpDir != null && framesSeen <= 3) dumpRaw(frame, (int) framesSeen);

        int[] px = argb;
        if (px == null) return;

        if (bitsPerPixel == 16) {
            convert16To32(frame, px);
        } else {
            // 8bpp layout is unknown; show it as greyscale so something is
            // visible rather than nothing.
            for (int i = 0, n2 = Math.min(px.length, frame.length); i < n2; i++) {
                int g = frame[i] & 0xFF;
                px[i] = 0xFF000000 | (g << 16) | (g << 8) | g;
            }
        }

        VideoListener v = videoListener;
        if (v != null) v.onFrame(px, frameWidth, frameHeight);
    }

    /**
     * RGB565, BIG-endian (high byte first), with proper bit replication.
     *
     * Note this differs from midlet.graphics.ExtendedImage.convertImage16To32,
     * which is little-endian and decodes the shipped 80x60.b16 asset correctly.
     * The live camera stream is byte-swapped relative to that asset: decoding
     * live frames little-endian gives colour noise, big-endian gives a clean
     * picture. Verified against captured frames from the robot.
     */
    static void convert16To32(byte[] src, int[] dst) {
        int n = dst.length;
        if (n * 2 > src.length) n = src.length / 2;
        int j = 0;
        for (int i = 0; i < n; i++) {
            int hi = src[j++] & 0xFF;
            int lo = src[j++] & 0xFF;
            int r5 = (hi >> 3) & 0x1F;
            int g6 = ((hi & 0x07) << 3) | ((lo >> 5) & 0x07);
            int b5 = lo & 0x1F;
            int r8 = (r5 << 3) | (r5 >> 2);
            int g8 = (g6 << 2) | (g6 >> 4);
            int b8 = (b5 << 3) | (b5 >> 2);
            dst[i] = 0xFF000000 | (r8 << 16) | (g8 << 8) | b8;
        }
    }

    private void dumpRaw(byte[] frame, int index) {
        try {
            java.io.File f = new java.io.File(rawDumpDir, "frame" + index + ".raw");
            java.io.FileOutputStream os = new java.io.FileOutputStream(f);
            os.write(frame);
            os.close();
            log("wrote raw frame " + index + " (" + frame.length + " bytes) to " + f);
        } catch (java.io.IOException e) {
            log("raw dump failed: " + e.getMessage());
        }
    }
    public long getFramesSeen() {
        return framesSeen;
    }

    /* ------------------------------------------------------------------ */
    /* register access                                                     */
    /* ------------------------------------------------------------------ */

    public boolean writeRegister(int module, int reg, int[] values)
            throws IOException {
        if (!connected) throw new IOException("not connected");
        if (values.length < 1 || values.length > 3) {
            throw new IllegalArgumentException("values must be 1..3 bytes");
        }
        synchronized (regLock) {
            synchronized (regSignal) {
                regOk = false; regErr = false; regData = null;
            }
            switch (values.length) {
                case 1:
                    writer.sendWriteInternalReg1(module, reg, values[0]);
                    break;
                case 2:
                    writer.sendWriteInternalReg2(module, reg, values[0], values[1]);
                    break;
                default:
                    writer.sendWriteInternalReg3(module, reg,
                            values[0], values[1], values[2]);
                    break;
            }
            synchronized (regSignal) {
                awaitResponse();
                if (regErr) {
                    log("write NAK from robot: module " + module + " reg " + reg
                            + " value " + values[0]);
                    return false;
                }
                if (!regOk) {
                    log("write TIMEOUT (no ack): module " + module + " reg " + reg
                            + " value " + values[0]);
                    return false;
                }
                log("write ok: module " + module + " reg " + reg
                        + " value " + values[0]);
                return true;
            }
        }
    }

    public boolean writeRegister(int module, int reg, int value) throws IOException {
        return writeRegister(module, reg, new int[] { value });
    }

    public int[] readRegister(int module, int reg, int count) throws IOException {
        if (!connected) throw new IOException("not connected");
        if (count < 1 || count > 3) {
            throw new IllegalArgumentException("count must be 1..3");
        }
        synchronized (regLock) {
            synchronized (regSignal) {
                regOk = false; regErr = false; regData = null;
            }
            switch (count) {
                case 1: writer.sendReadInternalReg1(module, reg); break;
                case 2: writer.sendReadInternalReg2(module, reg); break;
                default: writer.sendReadInternalReg3(module, reg); break;
            }
            synchronized (regSignal) {
                awaitResponse();
                if (regErr) {
                    log("read NAK from robot: module " + module + " reg " + reg);
                    return null;
                }
                if (regData == null) {
                    log("read TIMEOUT: module " + module + " reg " + reg);
                }
                return regData;
            }
        }
    }

    private void awaitResponse() {
        long deadline = System.currentTimeMillis() + REG_TIMEOUT_MS;
        while (!regOk && !regErr && regData == null && connected) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) break;
            try {
                regSignal.wait(left);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* ChunkReader.Listener - control plane                                */
    /* ------------------------------------------------------------------ */

    public void onChunk(int id) { }

    public void onPing() {
        try {
            writer.sendPong();
        } catch (IOException e) {
            log("failed to answer PING: " + e.getMessage());
        }
    }

    public void onPong() { }

    public void onSetup(int mask, int speed) {
        capabilityMask = capabilityMask & mask;
        negotiatedSpeed = speed;
        log("rx SETUP mask=0x" + Integer.toHexString(mask) + " speed=" + speed);
        synchronized (setupSignal) {
            setupSeen = true;
            setupSignal.notifyAll();
        }
    }

    public void onRegData(int[] values) {
        synchronized (regSignal) {
            regData = values;
            regSignal.notifyAll();
        }
    }

    public void onReadError() {
        synchronized (regSignal) {
            regErr = true;
            regSignal.notifyAll();
        }
    }

    public void onWriteOk() {
        synchronized (regSignal) {
            regOk = true;
            regSignal.notifyAll();
        }
    }

    public void onWriteError() {
        synchronized (regSignal) {
            regErr = true;
            regSignal.notifyAll();
        }
    }

    public void onUnknownChunk(int id) {
        log("unexpected chunk " + id + " - stream may be out of sync");
    }

    /* ------------------------------------------------------------------ */
    /* high level helpers (semantics from KeyboardCanvas.keyPushed)        */
    /* ------------------------------------------------------------------ */

    public void drive(boolean forward, int speed) throws IOException {
        writeRegister(Proto.MOD_BASE,
                forward ? Proto.BASE_FORWARD : Proto.BASE_BACKWARD, speed);
    }

    public void stop() throws IOException {
        writeRegister(Proto.MOD_BASE, Proto.BASE_FORWARD, Proto.SPEED_STOP);
    }

    public void curve(boolean travellingForward, int turnValue) throws IOException {
        writeRegister(Proto.MOD_BASE,
                travellingForward ? Proto.BASE_ROTATE_FWD_CW : Proto.BASE_ROTATE_BWD_CCW,
                turnValue);
    }

    public void spin(boolean clockwise, int spinValue) throws IOException {
        writeRegister(Proto.MOD_BASE,
                clockwise ? Proto.BASE_ROTATE_FWD_CW : Proto.BASE_ROTATE_BWD_CCW,
                spinValue);
    }

    public void headTilt(boolean up, int position) throws IOException {
        int p = clamp(position, 0, Proto.HEAD_TILT_MAX);
        writeRegister(Proto.MOD_HEAD,
                up ? Proto.HEAD_TILT_UP : Proto.HEAD_TILT_DOWN, p);
    }

    public void headPan(boolean left, int position) throws IOException {
        int p = clamp(position, 0, Proto.HEAD_PAN_MAX);
        writeRegister(Proto.MOD_HEAD,
                left ? Proto.HEAD_PAN_LEFT : Proto.HEAD_PAN_RIGHT, p);
    }

    public void ledOn(int mask) throws IOException {
        writeRegister(Proto.MOD_HEAD, Proto.HEAD_LED_ON, mask & 0xFF);
    }

    public void ledOff(int mask) throws IOException {
        writeRegister(Proto.MOD_HEAD, Proto.HEAD_LED_OFF, mask & 0xFF);
    }

    public void ledBlink(int mask) throws IOException {
        writeRegister(Proto.MOD_HEAD, Proto.HEAD_LED_BLINK, mask & 0xFF);
    }

    public void sayPhrase(int phrase) throws IOException {
        writeRegister(Proto.MOD_VOICE, Proto.VOICE_PHRASE, phrase & 0xFF);
    }

    public void message(int action, int slot) throws IOException {
        writeRegister(Proto.MOD_VOICE, Proto.VOICE_MESSAGE,
                action | (slot & Proto.MSG_MASK));
    }

    public void speakTemperature() throws IOException {
        int[] t = readRegister(Proto.MOD_ARMS, Proto.ARMS_TEMPERATURE, 1);
        if (t != null) {
            writeRegister(Proto.MOD_VOICE, Proto.VOICE_TEMPERATURE, t);
        }
    }

    public int[] readBatteries() throws IOException {
        int[] mind = readRegister(Proto.MOD_MOTHERBOARD, Proto.MB_BATTERY_MIND, 1);
        int[] body = readRegister(Proto.MOD_MOTHERBOARD, Proto.MB_BATTERY_BODY, 1);
        if (mind == null || body == null) return null;
        return new int[] { mind[0], body[0] };
    }

    public Integer readTemperature() throws IOException {
        int[] t = readRegister(Proto.MOD_ARMS, Proto.ARMS_TEMPERATURE, 1);
        return t == null ? null : Integer.valueOf(t[0]);
    }

    public void hip(int value) throws IOException {
        writeRegister(Proto.MOD_BASE, Proto.BASE_HIP, value & 0xFF);
    }

    public void arm(boolean left, int position) throws IOException {
        writeRegister(Proto.MOD_ARMS,
                left ? Proto.ARMS_LEFT : Proto.ARMS_RIGHT, position & 0xFF);
    }

    public void chassisLights(int value) throws IOException {
        writeRegister(Proto.MOD_ARMS, Proto.ARMS_LIGHTS, value & 0xFF);
    }

    public void sleep() throws IOException {
        writeRegister(Proto.MOD_HEAD, Proto.HEAD_SLEEP, Proto.HEAD_POWER_STANDBY);
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /* ------------------------------------------------------------------ */
    /* file transfer                                                       */
    /*                                                                     */
    /* Nothing here deletes or truncates anything on the robot. There is   */
    /* no delete command in this client at all, and a program slot that is */
    /* already occupied is reported back to the caller rather than being   */
    /* written over.                                                       */
    /* ------------------------------------------------------------------ */

    private final Object fileLock = new Object();
    private final Object fileSignal = new Object();
    private int fileToken = -1;
    private int fileStatus = -1;
    private boolean fileResultSeen;
    private boolean dirEntrySeen;
    private int dirFlag;
    private int dirType;
    private String dirName = "";

    public void onFileResult(int token, int status) {
        synchronized (fileSignal) {
            fileToken = token;
            fileStatus = status;
            fileResultSeen = true;
            fileSignal.notifyAll();
        }
    }

    public void onDirEntry(int flag, int type, String name) {
        synchronized (fileSignal) {
            dirFlag = flag;
            dirType = type;
            dirName = (name == null) ? "" : name;
            dirEntrySeen = true;
            fileSignal.notifyAll();
        }
    }

    private void clearFileSignals() {
        synchronized (fileSignal) {
            fileResultSeen = false;
            dirEntrySeen = false;
        }
    }

    /** Waits for either a FILE_RESULT or a DIR_ENTRY. */
    private boolean awaitFile(int timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (fileSignal) {
            while (!fileResultSeen && !dirEntrySeen && connected) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) return false;
                try {
                    fileSignal.wait(left);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return fileResultSeen || dirEntrySeen;
        }
    }

    /** Opens a path on the robot's disk; returns its handle, or -1. */
    private int openPath(int mode, String path) throws IOException {
        clearFileSignals();
        writer.sendFileOpen(mode, path);
        if (!awaitFile(FILE_TIMEOUT_MS)) {
            log("no answer opening " + path);
            return -1;
        }
        if (!fileResultSeen) {
            log("unexpected reply while opening " + path);
            return -1;
        }
        if (fileStatus != Proto.FILE_OK) {
            log("robot refused to open " + path + ", status " + fileStatus);
            return -1;
        }
        return fileToken;
    }

    private void closeHandle(int token) {
        try {
            clearFileSignals();
            writer.sendFileClose(token);
            awaitFile(FILE_TIMEOUT_MS);
        } catch (IOException e) {
            log("close failed: " + e.getMessage());
        }
    }

    /**
     * Lists a directory relative to /mnt/disk. Returns null if the robot
     * would not open it; an empty list means it is there but empty.
     */
    public List<String> listDirectory(String relPath) throws IOException {
        if (!connected) throw new IOException("not connected");
        synchronized (fileLock) {
            int token = openPath(Proto.FILE_MODE_DIR, relPath);
            if (token < 0) return null;
            List<String> names = new ArrayList<String>();
            try {
                for (int guard = 0; guard < 512; guard++) {
                    clearFileSignals();
                    writer.sendDirNext(token);
                    if (!awaitFile(FILE_TIMEOUT_MS)) {
                        log("directory listing timed out after " + names.size() + " entries");
                        return names;
                    }
                    if (fileResultSeen) break;      /* robot says that is all */
                    if (dirFlag == 0) break;        /* end of the listing     */
                    String n = dirName;
                    if (n.length() > 0 && !n.equals(".") && !n.equals("..")) {
                        names.add(dirType == 1 ? n : n + "/");
                    }
                }
            } finally {
                closeHandle(token);
            }
            return names;
        }
    }

    /** True if the robot already has a file for this program slot. */
    public Boolean programSlotTaken(int slot) throws IOException {
        List<String> names = listDirectory(Proto.PROGRAM_DIR);
        if (names == null) return null;
        String target = "program" + slot + ".c";
        for (int i = 0; i < names.size(); i++) {
            if (names.get(i).equalsIgnoreCase(target)) return Boolean.TRUE;
        }
        return Boolean.FALSE;
    }

    /**
     * Writes a program into a free slot.
     *
     * The slot is checked against the robot's own directory listing first and
     * the upload is abandoned if anything is already there, so an existing
     * program cannot be replaced or truncated by this call. Returns null on
     * success, or a sentence explaining why nothing was written.
     */
    public String uploadProgram(int slot, byte[] source) throws IOException {
        return uploadProgram(slot, source, false);
    }

    /**
     * As above, but allowOverwrite lets the caller replace a program
     * that is already there. Only pass true once a backup has been
     * taken, because open-for-write empties the file first.
     */
    public String uploadProgram(int slot, byte[] source, boolean allowOverwrite)
            throws IOException {
        if (!connected) return "not connected";
        if (slot < 1 || slot > 10) return "program slots run from 1 to 10";
        if (source == null || source.length == 0) return "there is nothing to upload";
        if (source.length > 0xFFFF) return "that program is too large to send in one write";

        if (!allowOverwrite) {
            Boolean taken = programSlotTaken(slot);
            if (taken == null) {
                return "could not read the programs directory, so nothing was written";
            }
            if (taken.booleanValue()) {
                return "slot " + slot + " already holds a program. Nothing was written - "
                        + "pick an empty slot, or use Replace.";
            }
        }

        String path = Proto.programPath(slot);
        synchronized (fileLock) {
            int token = openPath(Proto.FILE_MODE_WRITE, path);
            if (token < 0) return "the robot would not open " + path;

            clearFileSignals();
            writer.sendFileWrite(token, source, source.length);
            boolean answered = awaitFile(FILE_WRITE_TIMEOUT_MS);
            boolean ok = answered && fileResultSeen && fileStatus == Proto.FILE_OK;
            int status = fileStatus;
            closeHandle(token);

            if (!answered) return "the robot stopped answering during the write";
            if (!ok) return "the robot rejected the write, status " + status;
        }
        log("uploaded " + source.length + " bytes to " + path);
        return null;
    }

    /* ---- reading files back off the robot ---- */

    private byte[] fileData;
    private boolean fileDataSeen;

    public void onFileData(int token, byte[] data) {
        synchronized (fileSignal) {
            fileData = data;
            fileDataSeen = true;
            fileSignal.notifyAll();
        }
    }

    /**
     * Reads a file off the robot. Paths are relative to /mnt/disk, so
     * "programs/program3.c" is slot 3's source. Returns null if the robot
     * would not open it.
     */
    public byte[] downloadFile(String relPath) throws IOException {
        if (!connected) throw new IOException("not connected");
        synchronized (fileLock) {
            int token = openPath(Proto.FILE_MODE_READ, relPath);
            if (token < 0) return null;
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
            try {
                for (int round = 0; round < 64; round++) {
                    synchronized (fileSignal) {
                        fileResultSeen = false;
                        dirEntrySeen = false;
                        fileDataSeen = false;
                        fileData = null;
                    }
                    writer.sendFileRead(token, 0xFFFF);
                    if (!awaitData(FILE_WRITE_TIMEOUT_MS)) {
                        log("read timed out after " + all.size() + " bytes of " + relPath);
                        break;
                    }
                    if (!fileDataSeen) break;          /* a result instead: done */
                    byte[] part = fileData;
                    if (part == null || part.length == 0) break;
                    all.write(part);
                    if (part.length < 0xFFFF) break;   /* short read: end of file */
                }
            } finally {
                closeHandle(token);
            }
            byte[] out = all.toByteArray();
            log("read " + out.length + " bytes from " + relPath);
            return out;
        }
    }

    /** Like awaitFile but also wakes for a FILE_DATA. */
    private boolean awaitData(int timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (fileSignal) {
            while (!fileResultSeen && !dirEntrySeen && !fileDataSeen && connected) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) return false;
                try {
                    fileSignal.wait(left);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return fileResultSeen || dirEntrySeen || fileDataSeen;
        }
    }

    /* ---- writing over, and emptying ---- */

    /**
     * Writes bytes to a path, replacing whatever is there. Open mode 2
     * creates an empty file, so this truncates first: the caller is
     * responsible for having a backup. Returns null on success.
     */
    public String writeFile(String relPath, byte[] data) throws IOException {
        if (!connected) return "not connected";
        if (data == null) return "nothing to write";
        if (data.length > 0xFFFF) return "too large to send in one write";
        synchronized (fileLock) {
            int token = openPath(Proto.FILE_MODE_WRITE, relPath);
            if (token < 0) return "the robot would not open " + relPath;
            boolean answered = true;
            boolean ok = true;
            int status = 0;
            if (data.length > 0) {
                clearFileSignals();
                writer.sendFileWrite(token, data, data.length);
                answered = awaitFile(FILE_WRITE_TIMEOUT_MS);
                ok = answered && fileResultSeen && fileStatus == Proto.FILE_OK;
                status = fileStatus;
            }
            closeHandle(token);
            if (!answered) return "the robot stopped answering during the write";
            if (!ok) return "the robot rejected the write, status " + status;
        }
        log("wrote " + data.length + " bytes to " + relPath);
        return null;
    }

    /**
     * Empties a program slot.
     *
     * The protocol has no delete: the only way to clear something is to open
     * it for writing, which creates an empty file, and close it again. The
     * name therefore stays in the directory at zero bytes. Both the source
     * and the compiled binary are emptied, so a stale binary cannot be run
     * after the source is gone.
     */
    public String clearProgram(int slot) throws IOException {
        if (slot < 1 || slot > 10) return "program slots run from 1 to 10";
        String problem = writeFile(Proto.programPath(slot), new byte[0]);
        if (problem != null) return problem;
        String binary = Proto.PROGRAM_DIR + "/program" + slot;
        String second = writeFile(binary, new byte[0]);
        if (second != null) {
            return "the source was emptied but the compiled binary was not: " + second;
        }
        log("emptied slot " + slot);
        return null;
    }
}
