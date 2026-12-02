# I-Droid:01 / I-Qbot protocol

Everything below was reconstructed from the 2006 clients and verified against a
real robot. Where a value is still a guess it says so.

## Transport

Classic Bluetooth serial port profile.

| | |
|---|---|
| Service UUID | `00001101-0000-1000-8000-00805F9B34FB` |
| RFCOMM channel | 1 |
| Pairing PIN | `0000` |
| Device name | `I-Droid01` |

The robot accepts **one connection at a time**.

## Framing

There is no framing. A message is one command byte followed by a payload whose
length is fixed per command. No length field, no sync byte, no checksum, no
escaping. Both sides have to agree on the payload size of every command, and a
desynchronised stream never recovers by itself.

## Handshake

After connecting, the client sends `SETUP`:

```
[3][capabilities][speed]
```

`capabilities` is a bit mask of what the client wants to use:

| bit | meaning |
|---|---|
| 1 | internal registers |
| 2 | I2C bus |
| 4 | audio |
| 8 | video |
| 16 | messages |
| 32 | debug |
| 64 | file transfer |
| 128 | extension |

Register access and video are therefore `1 | 8 = 9`.

`speed` is an index into the robot's baud table, not a baud rate. Index 24 is
the fastest the robot accepts and is what the PC remote also negotiates; its
status bar then reports 921600, while the phone client's table tops out at
230400. Higher indices are rejected.

The robot answers with its own `SETUP`, and from then on either side may send
`PING` (1), which the other answers with `PONG` (2). `DISCONNECT` (4) ends the
session cleanly.

## Chunk ids

| id | name | payload |
|---|---|---|
| 1 | ping | - |
| 2 | pong | - |
| 3 | setup | capabilities, speed |
| 4 | disconnect | - |
| 10 | video config | width/8, format byte, fps |
| 11 | video start | block size, 2 bytes MSB first |
| 12 | video stop | - |
| 13 | video block | block of pixel data |
| 17 | write 3 registers | regaddr, 3 values |
| 18 | write 2 registers | regaddr, 2 values |
| 19 | write 1 register | regaddr, value |
| 20 | write failed | - |
| 21 | write ok | - |
| 27 | read 3 registers | regaddr |
| 28 | read 2 registers | regaddr |
| 29 | read 1 register | regaddr |
| 30 | read failed | - |
| 31 / 32 / 33 | data, 1 / 2 / 3 bytes | the values read |

Reads and writes of 2 or 3 registers are **consecutive** registers starting at
`regaddr`. The three sonar sensors sit at 2/6, 2/7 and 2/8 precisely so that a
single `[27][70]` returns all three in one round trip.

Every write is acknowledged with 21 or 20. The acknowledgement is the only way
to tell a register that exists from one that does not: the robot NAKs addresses
it does not know, and silently accepts values it then ignores.

## Registers

A register is addressed by one byte:

```
regaddr = ((module & 7) << 5) | (register & 31)
```

| module | number |
|---|---|
| system and camera | 0 |
| head | 1 |
| base | 2 |
| voice | 3 |
| motherboard | 3 |
| arms | 4 |

Voice and motherboard really do share module 3 and partition the register
space: voice takes 1-6, 9 and 15, motherboard takes 7-8 and 10-14.

### System and camera (module 0)

Module 0 is not in the phone client's module list at all; the PC remote uses
it for the camera, the on-board programs and the power mode.

| reg | meaning |
|---|---|
| 1 | sight tracking, 1 on / 0 off |
| 2 | programs: 0 stop, 1 run, 2 compile |
| 3 | take a photo, write 1 |
| 4 | program number to run |
| 8 | camera auto: bit 1 auto exposure, bit 2 auto white balance |
| 10 | power mode; 85 resets the robot |
| 16, 17 | file-transfer paths and handles |

### Head (module 1)

| reg | meaning |
|---|---|
| 1 | tilt up, absolute position 0-4 |
| 2 | tilt down |
| 3 | pan right, absolute position 0-12, 6 is straight ahead |
| 4 | pan left |
| 5 | LEDs on, bit mask |
| 6 | LEDs off, bit mask |
| 7 | LEDs blink, bit mask |
| 8 | basic behaviour, bit mask |
| 9 | sound and touch |
| 10 | sleep: 255 standby, 85 reset |

LED bits: 1 left ear, 2 left eye yellow, 4 left eye red, 8 left eye green,
16 right ear, 32 right eye yellow, 64 right eye red, 128 right eye green.

### Base (module 2)

| reg | meaning |
|---|---|
| 1 | forward |
| 2 | backward |
| 3 | rotate forward / clockwise |
| 4 | rotate backward / anticlockwise |
| 5 | basic behaviour: **bit 0 obstacle avoidance, bit 1 sonar power** |
| 6, 7, 8 | ultrasound left, centre, right |
| 9 | chassis: **bit 4 motor enable**, low nibble 4 up / 8 down |
| 11, 12 | drive speed left, right |
| 13-16 | drive distance, two 16-bit values |

**Registers 1 and 2 (forward, backward)** take a mode byte:

| value | meaning |
|---|---|
| 0 | stop |
| 1 | go, normal speed |
| 2 | go, quick |
| 16 + speed | travel 50 cm and stop |
| 32 + speed | use the per-wheel speeds in 2/11 and 2/12 |
| 64 + speed | use the PID speed loop |

**Registers 3 and 4 are the turns.** Register 3 turns clockwise, or arcs while
driving forward; register 4 turns anticlockwise, or arcs while reversing:

| value | meaning |
|---|---|
| 16 | spin on the spot |
| 17, 18, 19, 20 | turn 45, 90, 135, 180 degrees |
| 32, 33 | gentle arc left, right |
| 64, 65 | tight arc left, right |

The other six bits of register 5 are unidentified.

### Arms (module 4)

| reg | meaning |
|---|---|
| 1 | left arm: 2 up, 4 down, 0 stop |
| 2 | right arm, same values |
| 3 | navigation lights (wheels): **1 on, 2 off** |
| 4 | temperature |
| 5, 6 | digital in/out, direction |
| 7, 8 | analog in 1, 2 |
| 9, 10 | left, right tool - accepted but only pulse |
| 11 | **left tool power: 255 on, 0 off** |
| 12 | **right tool power** |

The arm byte is **(steps << 3) | direction**: the low three bits carry the
direction and the rest is how far to travel. Writing the bare direction (2 or
4) starts the arm moving and it keeps going until a 0 stops it, which is what
a press-and-hold button wants.

Arm registers are motion commands, not positions: write 2 to start moving up
and 0 to stop. A momentary button that sends the move on press and the stop on
release is the natural control.

Registers 11 and 12 appear in no DeAgostini client. 11 is what powers the
flashlight tool in the left socket. Registers 9 and 10, which the original jar
names left and right tool, are acknowledged by the robot but only flash the
tool for about half a second.

### Voice (module 3)

| reg | meaning |
|---|---|
| 1 | utterance id, see below |
| 2 | temperature |
| 3 | message slot: 0 stop, 32 delete, 64 record, 128 play, low 5 bits = slot |
| 4 | word set |
| 5 | command |
| 6 | extra sound |
| 9 | basic behaviour, bit mask |
| 15 | parameter |

The robot has **141 phrases and 17 sounds** burnt into it; both lists are in
`Phrases.java` in this repository, with the index each one answers to.

Register 1 is a single id space:

| value | meaning |
|---|---|
| 1 - 65 | say a number: value = number + 1 |
| 66 - 205 | speak a phrase: value = phrase index + 66 |
| 206 - 255 | play a sound: value = sound index + 206 |

### Voice behaviour bits (3/9)

| bit | behaviour | survives power off |
|---|---|---|
| 128 | listen for whistle / clap | yes |
| 64 | voice password | yes |
| 32 | sound output | no |
| 16 | voice recognition | no |
| 2 | send command | no |
| 1 | ears enabled | no |

Bits 8 and 4 are unidentified. Changing one bit is a read, modify, write of the
whole byte - there is no per-bit register.

### Motherboard (module 3)

| reg | meaning |
|---|---|
| 7 | battery, logic ("mind") |
| 8 | battery, motors ("body") |
| 10 | power mode |
| 11, 12 | LCD line 1, line 2 |
| 13 | LCD control |
| 14 | keypad readback |

Battery readings are raw ADC values, not percentages. Useful end points, taken
from the original client: logic 140 empty to 170 full, motors 115 empty to 165
full.

## Video

Three commands, then a stream of blocks.

```
[10][width / 8][((bitsPerPixel / 8 - 1) << 7) | (format & 0x7F)][fps]
[11][blockSizeHigh][blockSizeLow]
[12]
```

The robot answers the start with a header giving width, height and bits per
pixel, then sends `13` blocks until stopped.

Three traps, all of which cost me time:

1. **The robot lies about bits per pixel.** It reports 8 and then streams 16.
   Size your frame buffer from what you asked for, not from the answer, or you
   will assemble half frames and see a dense stipple pattern.
2. **The live stream is RGB565 big-endian.** The sample image shipped inside
   the 2006 jar is little-endian, so code written against the asset decodes the
   wire into noise. High byte first: red in bits 7-3, green split across both
   bytes, blue in the low 5 bits.
3. **160x120 is the hardware maximum.** Ask for 320x240 and the camera clamps
   to 160x120 without saying so.

Expect 0.4 to 0.6 fps at 160x120 and about 2 fps at 80x60. That is the
Bluetooth 2.0 link, not the robot and not the decoder.

## The LCD

The chest display is the one thing that is not a register write. Ask for
control, send both rows as raw bytes, then tell the display to refresh:

```
[19][109][16]              take control    (3/13 = 16)
[35][2][43][17][11]        header for the top row
<16 bytes>                 the top row, space padded to exactly 16
[43][17][12]               header for the bottom row
<16 bytes>                 the bottom row, space padded
[19][109][17]              show it         (3/13 = 17)
[19][109][1]               give control back
```

Both rows must be exactly 16 characters. The robot cannot write to its own
display while you hold control, so hand it back when you are done.

## Files on the robot's disk

Paths are relative to `/mnt/disk`, so `programs/program3.c` is the source
behind program slot 3 and `""` is the disk root. `..` escapes it, which is how
the PC remote reaches `../mmc` and `../usb`.

| direction | bytes | meaning |
|---|---|---|
| to robot | `40` `mode` `len` + path | open: mode 1 read, 2 write, 16 directory |
| from robot | `42` `token` `status` | result of any file command; status 0 is success, `token` is the handle |
| to robot | `43` `token` `lenLo` `lenHi` + data | write, little-endian length |
| to robot | `44` `token` ... | read |
| from robot | `45` ... | file data |
| to robot | `46` `token` | next directory entry |
| from robot | `47` `flag` `type` `nameLen` + name | one entry; flag 0 means no more, and then no name follows |
| to robot | `41` `token` | close |

Every command is answered with a `42`, so a transfer is a lockstep exchange.
A directory listing is: open with mode 16, then `46` repeatedly until the
answer is a `47` with flag 0 or a `42`, then close.

**The handshake has to ask for it.** Without `CAP_TRANSFER` (bit 64) in the
SETUP capability mask the robot ignores all of the above. A granted mask of
`0x49` is registers, video and transfer together.

Two things the official library documentation settles. Opening with mode 2
**creates an empty file**, so writing to a path that exists truncates it
first - there is no "create only if absent" mode, which is why an upload
that must not clobber anything has to list the directory itself. And a
relative path reaches the read-write flash partition while an **absolute
path reaches anywhere** on the robot's filesystem.

**There is no delete.** The whole transfer interface is open, close, read,
write and directory listing; the library exposes only `openInputStream` and
`openOutputStream`. The nearest thing to removing a file is opening it for
writing and closing it again, which leaves the name in place at zero bytes.

## A polling loop that works

The PC remote polls on a timer, and it is a good model:

```
[27][70]   read 3 - sonar left, centre, right in one round trip
[29][132]  read 1 - arm temperature
[28][103]  read 2 - both batteries
[1]        ping
```

Four round trips per tick for the whole sensor set.

## The robot also runs its own programs

Registers are not the only way in. The robot stores and runs small C-like
programs, and the file transfer chunks (40, 41, 43, 44, 46) upload them. Those
programs call an on-board API, which is a second, higher-level interface to the
same hardware:

```
move_speed(percent)        turn(degrees, speed)
left_arm(0..15)            right_arm(0..15)
head_pan(0..12)            head_tilt(0..4)
hand_stop()
lcd_clear()                lcd_write_string(row, col, text)
urc_load(code, file)       ir_compare(a, b)
wait_for(urc, update)      start(behavior)
```

Infrared codes the robot has learned live in `/mnt/disk/ircodes/NNN.dat`, and a
program can match an incoming signal against them to trigger a function. This
is how a universal remote ends up driving the robot.

The absolute ranges in that API are also the answer to a question the register
map does not settle: head pan runs 0 to 12 with 6 straight ahead, head tilt 0
to 4 with 2 level, arms 0 to 15.

## How this was worked out

The 2006 Java clients are unobfuscated, so the MIDlet's `communication.*`
classes read almost like source. 23 of the 28 classes are byte-identical
between the phone client and the PC remote, which makes the two a check on each
other.

What bytecode cannot tell you is which registers the firmware actually honours.
That came from the robot itself - write a value, watch the ACK, watch the
robot - and, for several registers, from Tim Jackson's Windows remote, which is
a .NET assembly and so readable in the same way.

The honest summary: the register *names* come from DeAgostini's code, the
register *behaviour* comes from the robot, and anything marked unidentified
above is still open.
