package nl.iqbot.control;

import java.io.IOException;
import java.io.InputStream;

/**
 * Robot -> client chunk decoder. Port of communication.protocol.ChunkReader.
 *
 * The original polled InputStream.available() on some handsets; on Android a
 * BluetoothSocket stream blocks correctly, so we use plain blocking reads.
 *
 * The protocol carries no length prefix, sync byte or checksum, so a single
 * lost byte desynchronises the stream permanently. The only recovery is to
 * drop the link and reconnect.
 */
public class ChunkReader {

    public interface Listener {
        void onChunk(int id);
        void onPing();
        void onPong();
        void onSetup(int capabilityMask, int speed);
        void onRegData(int[] values);
        void onReadError();
        void onWriteOk();
        void onWriteError();

        /** Robot's accepted video parameters. */
        void onVideoConfig(int width, int height, int bpp, int pixelFormat, int frameRate);

        /**
         * Robot's VIDEO_START reply. Both raw bytes are handed over untouched
         * because the original encodes this field MSB-first but decodes it
         * LSB-first; the client decides which reading is sane.
         */
        void onVideoStart(int rawFirst, int rawSecond);

        void onVideoStop();

        /** Buffer to read the next VIDEO_BLOCK into, or null if not streaming. */
        byte[] onVideoGetBlock();

        void onVideoSetBlock(byte[] block);

        /** Answer to every file command: the handle and a status, 0 = ok. */
        void onFileResult(int token, int status);

        /**
         * One directory entry. flag 0 means there are no more, and in that
         * case the robot sends no name after it.
         */
        void onDirEntry(int flag, int type, String name);

        /** Payload of a read. An empty array means end of file. */
        void onFileData(int token, byte[] data);

        void onUnknownChunk(int id);
    }

    private volatile InputStream input;
    private volatile boolean cancelled;
    private Listener listener;

    private final byte[] buf2 = new byte[2];
    private final byte[] buf3 = new byte[3];

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void attachInput(InputStream in) {
        this.cancelled = false;
        this.input = in;
    }

    public void cancel() {
        this.cancelled = true;
    }

    private static int unsigned(byte b) {
        return b & 0xFF;
    }

    private static int bit(byte b, int n) {
        return (b >> n) & 1;
    }

    private static int bits(byte b, int from, int count) {
        return (b >> from) & ((1 << count) - 1);
    }

    private int readByte() throws IOException {
        if (cancelled) return -1;
        InputStream in = this.input;
        if (in == null) return -1;
        int v = in.read();
        if (v < 0) return -1;
        return v;
    }

    private boolean readBytes(byte[] dst) throws IOException {
        return readBytes(dst, dst.length);
    }

    private boolean readBytes(byte[] dst, int len) throws IOException {
        InputStream in = this.input;
        if (in == null) return false;
        int off = 0;
        while (off < len) {
            if (cancelled) return false;
            int n = in.read(dst, off, len - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }

    /**
     * Reads and dispatches exactly one chunk.
     * @return false when the stream ended or the reader was cancelled.
     */
    public boolean receiveChunk() throws IOException {
        int id = readByte();
        if (id < 0) return false;

        Listener l = this.listener;
        if (l != null) l.onChunk(id);

        switch (id) {
            case Proto.PING:
                if (l != null) l.onPing();
                return true;

            case Proto.PONG:
                if (l != null) l.onPong();
                return true;

            case Proto.SETUP:
                if (!readBytes(buf2)) return false;
                if (l != null) l.onSetup(unsigned(buf2[0]), 9600 * unsigned(buf2[1]));
                return true;

            /* ---- video ---- */

            case Proto.VIDEO_CONFIG:
                if (!readBytes(buf3)) return false;
                if (l != null) {
                    int scale = unsigned(buf3[0]);
                    l.onVideoConfig(
                            8 * scale,                       // width
                            6 * scale,                       // height, derived
                            8 * (bit(buf3[1], 7) + 1),       // 8 or 16 bpp
                            bits(buf3[1], 0, 7),             // pixel format
                            unsigned(buf3[2]));              // frame rate
                }
                return true;

            case Proto.VIDEO_START:
                if (!readBytes(buf2)) return false;
                if (l != null) l.onVideoStart(unsigned(buf2[0]), unsigned(buf2[1]));
                return true;

            case Proto.VIDEO_STOP:
                if (l != null) l.onVideoStop();
                return true;

            case Proto.VIDEO_BLOCK: {
                if (l == null) return false;
                byte[] block = l.onVideoGetBlock();
                if (block == null) {
                    // We cannot know how many bytes to skip, so the stream is
                    // unrecoverable from here.
                    return false;
                }
                if (!readBytes(block)) return false;
                l.onVideoSetBlock(block);
                return true;
            }

            /* ---- internal registers ---- */

            case Proto.INTERNAL_DATA1: {
                int b = readByte();
                if (b < 0) return false;
                if (l != null) l.onRegData(new int[] { b });
                return true;
            }

            case Proto.INTERNAL_DATA2:
                if (!readBytes(buf2)) return false;
                if (l != null) l.onRegData(new int[] { unsigned(buf2[0]), unsigned(buf2[1]) });
                return true;

            case Proto.INTERNAL_DATA3:
                if (!readBytes(buf3)) return false;
                if (l != null) l.onRegData(new int[] {
                        unsigned(buf3[0]), unsigned(buf3[1]), unsigned(buf3[2]) });
                return true;

            case Proto.INTERNAL_READERR:
                if (l != null) l.onReadError();
                return true;

            case Proto.INTERNAL_WRITEOK:
                if (l != null) l.onWriteOk();
                return true;

            case Proto.INTERNAL_WRITEERR:
                if (l != null) l.onWriteError();
                return true;

            /* ---- file transfer ---- */

            case Proto.FILE_RESULT:
                if (!readBytes(buf2)) return false;
                if (l != null) l.onFileResult(unsigned(buf2[0]), unsigned(buf2[1]));
                return true;

            case Proto.DIR_ENTRY: {
                if (!readBytes(buf3)) return false;
                int flag = unsigned(buf3[0]);
                int type = unsigned(buf3[1]);
                int nameLen = unsigned(buf3[2]);
                String name = "";
                if (flag > 0 && nameLen > 0) {
                    byte[] nb = new byte[nameLen];
                    if (!readBytes(nb)) return false;
                    name = new String(nb, "US-ASCII");
                }
                if (l != null) l.onDirEntry(flag, type, name);
                return true;
            }

            case Proto.FILE_DATA: {
                // [45][token][length low][length high] then that many bytes.
                if (!readBytes(buf3)) return false;
                int token = unsigned(buf3[0]);
                int len = unsigned(buf3[1]) | (unsigned(buf3[2]) << 8);
                byte[] data = new byte[len];
                if (len > 0 && !readBytes(data)) return false;
                if (l != null) l.onFileData(token, data);
                return true;
            }

            default:
                if (l != null) l.onUnknownChunk(id);
                return true;
        }
    }
}
