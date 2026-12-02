/*
 * program3.c - Patrol
 *
 * I-Droid:01 wanders about and keeps itself out of trouble, using its three
 * ultrasound sensors. The chest display shows what it can see, the eye LEDs
 * show what it is doing, and the flashlight in the left arm socket is
 * switched on while it drives.
 *
 *   green        : the way ahead is clear
 *   yellow       : something alongside, edging away from it
 *   red          : blocked, backing off and turning
 *   red blinking : given up, something has it boxed in
 *
 * Upload to the robot as  /mnt/disk/programs/program3.c  then compile and
 * run it from program slot 3.
 *
 * Written against the RoboTech C-Like Library 1.1 reference.
 */

#include "c-like.h"
#include "robot.h"

/* ---- tuning. Distances are centimetres, speeds are percent ---- */
int CRUISE_SPEED = 35;   /* forward speed when the way is clear */
int TURN_SPEED   = 45;   /* how briskly it turns away           */
int NEAR_CM      = 45;   /* something alongside                 */
int STOP_CM      = 28;   /* something in the way                */
int BACK_OFF_CM  = 20;   /* how far to reverse out of trouble   */
int GIVE_UP      = 5;    /* blocked this often in a row = stop  */

int blocked = 0;

declare(behavior(Patrol));

void show_distances(int l, int c, int r);
void turn_away(int l, int r);
void give_up();

define(behavior(Main))
{
	/* Motion commands return straight away, so the loop below stays
	   responsive and decides for itself how long a manoeuvre needs. */
	set_blocking(0);

	/* The robot has avoidance of its own. Switch it off: this program
	   does the avoiding, and the two would fight over the wheels. */
	obstacle_avoidance(0);

	lcd_clear();
	lcd_write_string(1, 1, "  I-Droid 01");
	lcd_write_string(2, 1, "    patrol");

	led_on(LED_GREEN);
	lights(1);          /* navigation lights on the wheels */
	left_tool(1);       /* the flashlight in the left arm  */

	say_phrase(57);     /* "Let's get started!" */
	msleep(2000);

	start(Patrol);
}

define(behavior(Patrol))
{
	int l;
	int c;
	int r;

	while (1) {
		/* Blocks until the sonar reports again, so the loop runs at
		   the sensor's own pace rather than spinning. */
		local(proximity) = wait_for(proximity, update);

		l = local(proximity).left;
		c = local(proximity).center;
		r = local(proximity).right;

		show_distances(l, c, r);

		if (c < STOP_CM) {
			/* Something straight ahead. Stop first, then reverse a
			   little and turn towards whichever side has more room. */
			base_stop();
			led_off(LED_GREEN);
			led_on(LED_RED);
			say_phrase(67);              /* "Avoid obstacles" */

			move_dist(BACK_OFF_CM, -30);
			msleep(2500);

			turn_away(l, r);

			led_off(LED_RED);
			led_on(LED_GREEN);

			blocked = blocked + 1;
			if (blocked >= GIVE_UP) {
				give_up();
			}
		} else if (l < NEAR_CM) {
			/* Wall on the left: curve away to the right. */
			blocked = 0;
			led_blink(LED_YELLOW);
			rotate(TURN_SPEED);
			msleep(500);
			move_speed(CRUISE_SPEED);
		} else if (r < NEAR_CM) {
			blocked = 0;
			led_blink(LED_YELLOW);
			rotate(-TURN_SPEED);
			msleep(500);
			move_speed(CRUISE_SPEED);
		} else {
			/* Clear ahead. */
			blocked = 0;
			led_off(LED_YELLOW);
			led_on(LED_GREEN);
			move_speed(CRUISE_SPEED);
		}
	}
}

/* Turns towards the side with the most room. turn() takes degrees and a
   speed; a positive speed turns clockwise, a negative one anticlockwise. */
void turn_away(int l, int r)
{
	if (l > r) {
		turn(70, -TURN_SPEED);
	} else {
		turn(70, TURN_SPEED);
	}
	msleep(2500);
}

/* Boxed in: stop everything, say so, and leave the lights off. */
void give_up()
{
	base_stop();
	led_off(LED_GREEN);
	led_blink(LED_RED);
	lcd_clear();
	lcd_write_string(1, 1, "   I am stuck");
	lcd_write_string(2, 1, " move me please");
	say_phrase(101);          /* "I can't find my way" */
	left_tool(0);
	lights(0);
	end();
}

/* The three sonar readings, in centimetres, across the two LCD rows. */
void show_distances(int l, int c, int r)
{
	lcd_clear();
	lcd_write_string(1, 1, "L");
	lcd_write_int(1, 3, l);
	lcd_write_string(1, 8, "C");
	lcd_write_int(1, 10, c);
	lcd_write_string(2, 1, "R");
	lcd_write_int(2, 3, r);
}
