# On-board programs

The robot runs its own programs. They are written in the C-like language
RoboTech shipped with it, stored on the robot's own disk, compiled there by
a cut-down TinyCC, and started either from the chest buttons or over
Bluetooth.

## Where programs live

```
/mnt/disk/programs/program<N>.c
```

`<N>` is the slot number you pick in the app. Slot 1 and 2 are usually taken
by whatever came with the robot, so new work goes in 3 and up.

## Getting one onto the robot

The Android app can do this itself, under **Programs on the robot**:
**List programs** shows what the robot has, and **Upload** writes the
bundled patrol program into the slot you name.

**Upload** refuses a slot that is already taken. **Replace** overwrites one
deliberately, **Clear** empties one, and **Backup** and **Restore** copy a
slot to and from the phone, under
`Android/data/nl.iqbot.control/files/backups`.

Replace, Restore and Clear each copy the slot to the phone before touching
it and stop if that copy fails, and each needs two taps. Clear empties the
file rather than removing it, because the protocol has no delete: the name
stays in the directory at zero bytes, and the compiled binary is emptied
too so a stale one cannot still be run.

## Running it

In the app, under **Programs**:

1. Type the slot number and press **Select**
2. Press **Compile** - the robot compiles the source it has on disk
3. Press **Run**

**Stop** halts it. The program also stops when the robot is reset.

## The language

Every program includes `c-like.h` and `robot.h` and must define a `Main`
behaviour. Work happens in behaviours, which are started from `Main` and
driven by sensor events:

```c
declare(behavior(Watch));

define(behavior(Main))
{
    start(Watch);
}

define(behavior(Watch))
{
    while (1) {
        local(proximity) = wait_for(proximity, update);
        if (local(proximity).center < 30) {
            say_phrase(99);        /* "Don't touch me!" */
        }
    }
}
```

`get(sensor)` reads a sensor, `wait_for(sensor, event)` blocks until it
reports. Sensors include `proximity` (`.left`, `.center`, `.right`, in cm),
`vision`, `sound_dir`, `voice_cmd`, `analog_in` and `digital_in`. Events are
`update` and `change`, plus per-sensor ones such as `min_change`.

Useful calls: `move_speed(-100..100)`, `move_dist(cm, speed)`,
`turn(degrees, speed)`, `rotate(speed)`, `base_up()`, `base_down()`,
`head_pan(0..12)`, `head_tilt(0..4)`, `left_arm(pos)`, `left_tool(on)`,
`lights(on)`, `led_on(LED_GREEN)`, `lcd_write_string(row, col, text)`,
`say_phrase(1..140)`, `play_sound(1..16)`, `say_number(-1999..1999)`,
`msleep(ms)`, `obstacle_avoidance(on)`, `set_blocking(mode)`, `end()`.

## What's here

**program3.c** - Patrol. The robot wanders, watches all three ultrasound
sensors, backs out of trouble and turns towards open space. The chest
display shows the three distances, the eye LEDs show its state, and the
flashlight in the left arm socket is on while it drives. After five
consecutive blocks it decides it is stuck, says so and stops.

Tune the constants at the top: cruising speed, how close counts as near,
and how far it reverses.
