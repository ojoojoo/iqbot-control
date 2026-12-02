package nl.iqbot.control;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Client -> robot chunk encoder. A faithful port of
 * communication.protocol.ChunkWriter; byte layouts are unchanged.
 */
public class ChunkWriter {

    private volatile OutputStream output;

    public void attachOutput(OutputStream out) {
        this.output = out;
    }

    public OutputStream detachOutput() {
        OutputStream o = this.output;
        this.output = null;
        return o;
    }

    private OutputStream out() throws IOException {
        OutputStream o = this.output;
        if (o == null) throw new IOException("not connected");
        return o;
    }

    /* ---- handshake / keepalive ---- */

    /** [3][capabilityMask][speed / 9600] */
    public synchronized void sendSetup(int capabilityMask, int speed) throws IOException {
        OutputStream o = out();
        o.write(Proto.SETUP);
        o.write(capabilityMask);
        o.write(speed / 9600);
        o.flush();
    }

    /**
     * Writes bytes straight to the link. The LCD text command is not a
     * register write and has no helper of its own, so it goes out this way.
     */
    public synchronized void sendRaw(byte[] data) throws IOException {
        OutputStream o = out();
        o.write(data);
        o.flush();
    }

    public synchronized void sendPing() throws IOException {
        OutputStream o = out();
        o.write(Proto.PING);
        o.flush();
    }

    public synchronized void sendPong() throws IOException {
        OutputStream o = out();
        o.write(Proto.PONG);
        o.flush();
    }

    public synchronized void sendDisconnect() throws IOException {
        OutputStream o = out();
        o.write(Proto.DISCONNECT);
        o.flush();
    }

    /* ---- internal register writes ---- */

    /** [19][regaddr][b1] */
    public synchronized void sendWriteInternalReg1(int module, int reg, int b1) throws IOException {
        OutputStream o = out();
        o.write(Proto.INTERNAL_WRITE1);
        o.write(Proto.regaddr(module, reg));
        o.write(b1);
        o.flush();
    }

    /** [18][regaddr][b1][b2] */
    public synchronized void sendWriteInternalReg2(int module, int reg, int b1, int b2) throws IOException {
        OutputStream o = out();
        o.write(Proto.INTERNAL_WRITE2);
        o.write(Proto.regaddr(module, reg));
        o.write(b1);
        o.write(b2);
        o.flush();
    }

    /** [17][regaddr][b1][b2][b3] */
    public synchronized void sendWriteInternalReg3(int module, int reg, int b1, int b2, int b3) throws IOException {
        OutputStream o = out();
        o.write(Proto.INTERNAL_WRITE3);
        o.write(Proto.regaddr(module, reg));
        o.write(b1);
        o.write(b2);
        o.write(b3);
        o.flush();
    }

    /* ---- internal register reads ---- */

    /** [29][regaddr] -> expects [31][b1] */
    public synchronized void sendReadInternalReg1(int module, int reg) throws IOException {
        OutputStream o = out();
        o.write(Proto.INTERNAL_READ1);
        o.write(Proto.regaddr(module, reg));
        o.flush();
    }

    /** [28][regaddr] -> expects [32][b1][b2] */
    public synchronized void sendReadInternalReg2(int module, int reg) throws IOException {
        OutputStream o = out();
        o.write(Proto.INTERNAL_READ2);
        o.write(Proto.regaddr(module, reg));
        o.flush();
    }

    /** [27][regaddr] -> expects [33][b1][b2][b3] */
    public synchronized void sendReadInternalReg3(int module, int reg) throws IOException {
        OutputStream o = out();
        o.write(Proto.INTERNAL_READ3);
        o.write(Proto.regaddr(module, reg));
        o.flush();
    }

    /* ---- video ----
     * Ported from ChunkWriter.sendConfigVideo / sendStartVideo / sendStopVideo.
     * Note the robot derives height itself as 6 * (width / 8), so the height
     * argument is validated by the caller but never transmitted. */

    /** [10][width/8][((bpp/8-1)<<7) | (pixelFormat & 0x7F)][frameRate] */
    public synchronized void sendConfigVideo(int width, int height, int bpp,
                                             int pixelFormat, int frameRate)
            throws IOException {
        OutputStream o = out();
        o.write(Proto.VIDEO_CONFIG);
        o.write(width / 8);
        o.write((((bpp / 8) - 1) << 7) | (pixelFormat & 0x7F));
        o.write(frameRate);
        o.flush();
    }

    /**
     * [11][blockSize >> 8][blockSize & 0xFF] - most significant byte first.
     *
     * The original ChunkReader decodes the robot's reply least significant
     * byte first, which contradicts this. Video was never wired up in either
     * shipped client, so the inconsistency was never caught. IqbotClient
     * resolves it by taking whichever interpretation divides the frame.
     */
    public synchronized void sendStartVideo(int blockSize) throws IOException {
        OutputStream o = out();
        o.write(Proto.VIDEO_START);
        o.write(blockSize >> 8);
        o.write(blockSize & 0xFF);
        o.flush();
    }

    public synchronized void sendStopVideo() throws IOException {
        OutputStream o = out();
        o.write(Proto.VIDEO_STOP);
        o.flush();
    }
}
