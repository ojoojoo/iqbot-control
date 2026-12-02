package nl.iqbot.control;

/**
 * I-Droid01 / I-Qbot wire protocol constants.
 *
 * Reconstructed from dea.robot.midlet.jar 1.5.11 (RoboTech srl, 2006) and
 * cross-checked against pcremote.jar, whose communication.* classes are
 * byte-identical for 23 of 28 classes and bytecode-identical for ChunkWriter.
 */
public final class Proto {

    private Proto() { }

    /* ---- chunk ids (communication.protocol.Chunk) ---- */
    public static final int PING             = 1;
    public static final int PONG             = 2;
    public static final int SETUP            = 3;
    public static final int DISCONNECT       = 4;
    public static final int VIDEO_CONFIG     = 10;
    public static final int VIDEO_START      = 11;
    public static final int VIDEO_STOP       = 12;
    public static final int VIDEO_BLOCK      = 13;
    public static final int INTERNAL_WRITE3  = 17;
    public static final int INTERNAL_WRITE2  = 18;
    public static final int INTERNAL_WRITE1  = 19;
    public static final int INTERNAL_WRITEERR = 20;
    public static final int INTERNAL_WRITEOK = 21;
    public static final int INTERNAL_READ3   = 27;
    public static final int INTERNAL_READ2   = 28;
    public static final int INTERNAL_READ1   = 29;
    public static final int INTERNAL_READERR = 30;
    public static final int INTERNAL_DATA1   = 31;
    public static final int INTERNAL_DATA2   = 32;
    public static final int INTERNAL_DATA3   = 33;

    /* ---- file transfer, as the PC remote drives it ----
     * Paths are relative to /mnt/disk, so "programs/program3.c" is the file
     * behind program slot 3. ".." escapes that directory. */
    public static final int FILE_OPEN   = 40;
    public static final int FILE_CLOSE  = 41;
    public static final int FILE_RESULT = 42;
    public static final int FILE_WRITE  = 43;
    public static final int FILE_READ   = 44;
    public static final int FILE_DATA   = 45;
    public static final int DIR_NEXT    = 46;
    public static final int DIR_ENTRY   = 47;

    public static final int FILE_MODE_READ  = 1;
    public static final int FILE_MODE_WRITE = 2;
    public static final int FILE_MODE_DIR   = 16;

    /** Status byte of FILE_RESULT: 0 is the only success. */
    public static final int FILE_OK = 0;

    public static final String PROGRAM_DIR = "programs";

    /** The file behind a program slot, as the robot names it. */
    public static String programPath(int slot) {
        return PROGRAM_DIR + "/program" + slot + ".c";
    }

    /* ---- capability bits (communication.protocol.Capability) ---- */
    public static final int CAP_INTERNAL  = 1;
    public static final int CAP_BUS       = 2;
    public static final int CAP_AUDIO     = 4;
    public static final int CAP_VIDEO     = 8;
    public static final int CAP_MESSAGE   = 16;
    public static final int CAP_DEBUG     = 32;
    public static final int CAP_TRANSFER  = 64;
    public static final int CAP_EXTENSION = 128;

    /* ---- modules (communication.handler.internal.InternalModule) ----
     * VOICE and MOTHERBOARD genuinely share module 3; they partition the
     * register space between them (voice 1-6,9,15 / motherboard 7-8,10-14). */
    public static final int MOD_HEAD        = 1;
    public static final int MOD_BASE        = 2;
    public static final int MOD_VOICE       = 3;
    public static final int MOD_MOTHERBOARD = 3;
    public static final int MOD_ARMS        = 4;

    /* ---- head registers / data ---- */
    public static final int HEAD_TILT_UP        = 1;
    public static final int HEAD_TILT_DOWN      = 2;
    public static final int HEAD_PAN_RIGHT      = 3;
    public static final int HEAD_PAN_LEFT       = 4;
    public static final int HEAD_LED_ON         = 5;
    public static final int HEAD_LED_OFF        = 6;
    public static final int HEAD_LED_BLINK      = 7;
    public static final int HEAD_BASIC_BEHAVIOR = 8;
    public static final int HEAD_SOUND_TOUCH    = 9;
    public static final int HEAD_SLEEP          = 10;

    public static final int HEAD_PAN_MAX  = 12;
    public static final int HEAD_TILT_MAX = 4;

    public static final int LED_LEFT_EAR          = 1;
    public static final int LED_LEFT_EYE_YELLOW   = 2;
    public static final int LED_LEFT_EYE_RED      = 4;
    public static final int LED_LEFT_EYE_GREEN    = 8;
    public static final int LED_RIGHT_EAR         = 16;
    public static final int LED_RIGHT_EYE_YELLOW  = 32;
    public static final int LED_RIGHT_EYE_RED     = 64;
    public static final int LED_RIGHT_EYE_GREEN   = 128;

    public static final int HEAD_POWER_STANDBY = 255;
    public static final int HEAD_POWER_RESET   = 85;

    /* ---- base registers / data ---- */
    public static final int BASE_FORWARD        = 1;
    public static final int BASE_BACKWARD       = 2;
    public static final int BASE_ROTATE_FWD_CW  = 3;
    public static final int BASE_ROTATE_BWD_CCW = 4;
    public static final int BASE_BASIC_BEHAVIOR = 5;
    public static final int BASE_ULTRASOUND1    = 6;
    public static final int BASE_ULTRASOUND2    = 7;
    public static final int BASE_ULTRASOUND3    = 8;
    public static final int BASE_HIP            = 9;

    public static final int SPEED_STOP = 0;
    public static final int SPEED_SLOW = 1;
    public static final int SPEED_FAST = 2;

    public static final int SPIN      = 16;
    public static final int SPIN_45   = 17;
    public static final int SPIN_90   = 18;
    public static final int SPIN_135  = 19;
    public static final int SPIN_180  = 20;
    public static final int SOFT_LEFT  = 32;
    public static final int SOFT_RIGHT = 33;
    public static final int HARD_LEFT  = 64;
    public static final int HARD_RIGHT = 65;

    /* ---- arms registers ---- */
    public static final int ARMS_LEFT         = 1;
    public static final int ARMS_RIGHT        = 2;
    public static final int ARMS_LIGHTS       = 3;
    public static final int ARMS_TEMPERATURE  = 4;
    public static final int ARMS_DIGITAL_INOUT = 5;
    public static final int ARMS_DIGITAL_DIR  = 6;
    public static final int ARMS_ANALOG_IN1   = 7;
    public static final int ARMS_ANALOG_IN2   = 8;
    public static final int ARMS_LEFT_TOOL    = 9;
    public static final int ARMS_RIGHT_TOOL   = 10;

    /* ---- voice registers / data ---- */
    public static final int VOICE_PHRASE         = 1;
    public static final int VOICE_TEMPERATURE    = 2;
    public static final int VOICE_MESSAGE        = 3;
    public static final int VOICE_WORDSET        = 4;
    public static final int VOICE_COMMAND        = 5;
    public static final int VOICE_SNDEXTRA       = 6;
    public static final int VOICE_BASIC_BEHAVIOR = 9;
    public static final int VOICE_PARAMETER      = 15;

    public static final int MSG_STOP   = 0;
    public static final int MSG_DELETE = 32;
    public static final int MSG_RECORD = 64;
    public static final int MSG_PLAY   = 128;
    public static final int MSG_MASK   = 31;
    public static final int MAX_MESSAGE = 2;

    public static final int VOICE_ENABLE_WHISTLE  = 128;
    public static final int VOICE_ENABLE_PASSWORD = 64;

    /* ---- motherboard registers / data ---- */
    public static final int MB_BATTERY_MIND = 7;
    public static final int MB_BATTERY_BODY = 8;
    public static final int MB_POWER_MODE   = 10;
    public static final int MB_LCD_LINE1    = 11;
    public static final int MB_LCD_LINE2    = 12;
    public static final int MB_LCD_CONTROL  = 13;
    public static final int MB_KEYBOARD     = 14;

    public static final int BATT_LOGIC_MAX  = 170;
    public static final int BATT_LOGIC_GOOD = 160;
    public static final int BATT_LOGIC_LOW  = 150;
    public static final int BATT_LOGIC_MIN  = 140;
    public static final int BATT_MOTORS_MAX  = 165;
    public static final int BATT_MOTORS_GOOD = 150;
    public static final int BATT_MOTORS_LOW  = 135;
    public static final int BATT_MOTORS_MIN  = 115;

    /** regaddr = ((module & 7) << 5) | (reg & 31) */
    public static int regaddr(int module, int reg) {
        return ((module & 7) << 5) | (reg & 31);
    }

    /** Percentage for a raw battery reading, clamped to 0..100. */
    public static int batteryPercent(int raw, int min, int max) {
        if (max <= min) return 0;
        int p = (raw - min) * 100 / (max - min);
        if (p < 0) return 0;
        if (p > 100) return 100;
        return p;
    }
}
