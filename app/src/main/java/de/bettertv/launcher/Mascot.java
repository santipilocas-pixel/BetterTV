package de.bettertv.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * "Pixel", the mascot of the home screen (an original character in the clock's pixel style),
 * in a small endless runner: runs along a pixel track, automatically jumps over obstacles,
 * collects stars, occasionally stumbles and sleeps at night.
 * Runs at approximately 30 frames per second and only while the home screen is visible.
 */
public class Mascot extends View {
    // Body: 14×12 cells. B = body, H = top highlight, S = bottom shadow, A = antenna, L/R = legs
    private static final String[] BODY = {
            "......A.......",
            "......A.......",
            "...HHHHHHHH...",
            "..BBBBBBBBBB..",
            ".BBBBBBBBBBBB.",
            ".BBBBBBBBBBBB.",
            ".BBBBBBBBBBBB.",
            ".BBBBBBBBBBBB.",
            ".BBBBBBBBBBBB.",
            "..SSSSSSSSSS..",
    };

    enum Emote { NONE, HEART, NOTE, STAR, BANG, QUESTION, SLEEP }

    /** For sound effects. */
    public interface Events {
        void onJump();
        void onStar();
        void onBump();
        default void onLand() {}
        default void onLevelUp(int level) {}
        default void onTalk(String text) {}
        default void onScream() {}
        default void onStartle() {}

        /** An obstacle (0 stone, 1 crate, 2 block) falls off the back of the track (screen coordinates). */
        default void onLeftBehind(int type, float screenX, float screenY) {}

        /** A stone crumbles (screen coordinates, size in px). */
        default void onCrumble(float screenX, float screenY, float size, int color) {}
    }

    private Events events;

    public void setEvents(Events e) { events = e; }

    public boolean isSleeping() { return night(); }

    private static final String[][] EMOTE_ICONS = {
            {},
            {".XX.XX.", "XXXXXXX", "XXXXXXX", ".XXXXX.", "..XXX..", "...X..."},
            {"...XXX.", "...X.X.", "...X..X", "...X...", ".XXX...", "XXXX...", ".XX...."},
            {"...X...", "...X...", "XXXXXXX", ".XXXXX.", ".XX.XX.", "X.....X"},
            {"..XX...", "..XX...", "..XX...", "..XX...", ".......", "..XX..."},
            {".XXXX..", "XX..XX.", "...XX..", "..XX...", ".......", "..XX..."},
            {"XXXX...", "..X....", ".X.....", "XXXX...", "....XXX", ".....X.", "....XXX"},
    };

    private static final int[] EMOTE_COLORS = {
            0, 0xFFE5484D, 0xFF1B2640, 0xFFFF8A1F,
            0xFFFF8A1F, 0xFF1B2640, 0xFF6E7BA8
    };

    private static final String[] STAR = {"..X..", ".XXX.", "XXXXX", ".XXX.", ".X.X."};

    private static final int BODY_COLOR = 0xFFF0884A, HIGHLIGHT = 0xFFFFA86B, SHADOW = 0xFFD06A33;
    private static final int INK = 0xFF2E2922, BUBBLE = 0xFF9CBDFF;

    // Game world in cells
    private static final float SPEED = 14f;         // Cells per second
    private static final float JUMP_V = 36f, GRAVITY = 56f; // ~1.3 s flight time, peak ~11.6 cells
    private static final float HERO_X = 40f;        // Character's left edge – far enough right to leave plenty of track behind
    // Hitbox = leg area (columns 2–11), so jumps feel fair
    private static final float HERO_L_OFF = 2f, HERO_R = HERO_X + 12f;
    private static final float GROUND_FROM_BOTTOM = 6f;

    static final class Thing {
        final int type; // 0 stone (3×2), 1 crate (3×3), 2 block (2×4), 3 star, 4 platform, 5 puddle
        float x;
        final float y;
        boolean gone, hit, miss;
        float len = 12;

        Thing(int type, float x, float y) {
            this.type = type;
            this.x = x;
            this.y = y;
        }

        float w() {
            return type == 0 ? 3 : type == 1 ? 3 : type == 2 ? 2 :
                    type == 4 ? len : type == 5 ? len : 5 * 0.8f;
        }

        float h() {
            return type == 0 ? 2 : type == 1 ? 3 : type == 2 ? 4 :
                    type == 4 ? 1.5f : type == 5 ? 0.4f : 5 * 0.8f;
        }

        /** Top edge of a platform (the height at which the character stands). */
        float top() { return y + 1.5f; }
    }

    private final Paint paint = new Paint(); // Intentionally no anti-aliasing: real pixels
    private final Paint soft = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Random rnd = new Random();
    private final List<Thing> things = new ArrayList<>();
    private float cell;

    private boolean running;
    private long start, lastFrame;
    private float scroll, nextSpawn = 20;
    private float jumpY, vy;
    private boolean airborne;
    private float stumble; // Seconds Pixel remains shaken
    private int stars;
    int stumbles, obstaclesSpawned, landings; // For testing
    final List<String> stumbleLog = new ArrayList<>(); // For testing: circumstances of each stumble
    private boolean simulating;
    private float floor; // Current standing height (0 = ground, otherwise platform)
    private boolean manual; // Player controls the character manually (colour buttons)
    private long lastInput;
    private int level = 1;
    private String speech;
    private long speechStart, nextChatter;
    private static final long MANUAL_TIMEOUT = 20000;

    // Chasing car (original character): follows Pixel and emits exhaust smoke
    private static final String[] CAR = {
            ".....BBBBBB.......",
            "....BWWBWWWB......",
            "...BWWWBWWWWB.....",
            "BBBBBBBBBBBBBBBBB.",
            "RBBBBOOOOOOOOBBBBY",
            "BBBBBBBBBBBBBBBBB.",
            "..KKK.......KKK...",
            "..KHK.......KHK...",
    };

    private static final float CAR_GAP = 22f; // Desired distance behind Pixel (cells)
    private float carX = HERO_X - CAR_GAP, carY, carVy;
    private boolean carAir;
    private float puffTimer, wheelPhase;

    // Chasing: collision (red flashing, screaming), looking back and getting startled
    private float hitTimer, lookBack, startle, sprint;
    private boolean chasing; // Car properly catches up after a stumble
    private long nextLookBack;
    int hits; // For testing
    private final List<float[]> puffs = new ArrayList<>(); // {x, y, age}
    private long nextBlink, blinkUntil;
    private long nextEmote, emoteStart;
    private boolean emoteOn;
    private Emote emote = Emote.NONE;
    private Boolean forceNight; // Preview only

    /** Frame interval in ms (33 = full speed, 50 = reduced; 0 = paused still image). */
    private int frameDelay = 33;

    public void setFrameDelay(int ms) {
        frameDelay = ms;
        lastFrame = SystemClock.uptimeMillis();
        invalidate();
    }

    public boolean isPaused() { return frameDelay == 0; }

    /** Weather in the game: 0 clear, 1 rain, 2 snow, 3 sun. */
    public static final int CLEAR = 0, RAIN = 1, SNOW = 2, SUN = 3;
    private int weather = CLEAR;
    private float nextPuddle = 12, sweatTimer;
    private final List<float[]> splashes = new ArrayList<>(); // {x(cells), y(cells above ground), vx, vy, age}

    public void setWeather(int w) {
        if (w == weather) return;
        weather = w;
        if (w != RAIN) {
            for (Iterator<Thing> it = things.iterator(); it.hasNext(); )
                if (it.next().type == 5) it.remove();
        }
        invalidate();
    }

    public int weather() { return weather; }

    public Mascot(Context c) { this(c, null); }

    public Mascot(Context c, AttributeSet a) {
        super(c, a);
        cell = 4 * getResources().getDisplayMetrics().density;
        soft.setColor(0x4D000000);
        long now = SystemClock.uptimeMillis();
        start = lastFrame = now;
        nextBlink = now + 2500;
        nextEmote = now + 12000;
        nextChatter = now + 6000;
        nextLookBack = now + 7000;
    }

    /** Button 0: Pixel jumps automatically. */
    public void jump() {
        if (!airborne && !night()) {
            vy = JUMP_V;
            airborne = true;
            if (events != null && forceNight == null) events.onJump();
        }
    }

    /** Colour buttons / button 0: player takes control and jumps. */
    public void playerJump() {
        if (night()) return;
        long now = SystemClock.uptimeMillis();
        if (!manual) {
            manual = true;
            say("You're playing!");
        }
        lastInput = now;
        jump();
    }

    public boolean isManual() { return manual; }

    public int level() { return level; }

    private float currentSpeed = SPEED;

    /** Road speed in pixels per second (for the conveyor belt to consume). */
    public float roadSpeedPx() { return currentSpeed * cell; }

    private long lastCrumbled = Long.MIN_VALUE;
    private final int[] screen = new int[2];

    /** Short message in a speech bubble. */
    public void say(String text) {
        speech = text;
        speechStart = SystemClock.uptimeMillis();
        if (events != null && forceNight == null) events.onTalk(text);
    }

    /** Small celebration, e.g. when an app is launched. */
    public void cheer() {
        jump();
        say("Have fun!");
    }

    private static final String[] CHATTER = {
            "Let's go!", "Whee!", "Collect stars!", "Pixel power!", "I'm running for you!",
            "Beautiful day today!", "Hop hop!", "Who wants to play?", "Press a color button!",
            "Hi Santi!", "I'm running on a jailbroken PlayStation 4!"
    };

    private String chatterLine() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);

        if (h >= 5 && h < 10 && rnd.nextInt(3) == 0) return "Good morning!";
        if (h >= 21 && rnd.nextInt(3) == 0)
            return rnd.nextBoolean() ? "Another episode?" : "Bedtime soon!";
        if (h >= 17 && h < 21 && rnd.nextInt(4) == 0) return "Beautiful evening!";

        return CHATTER[rnd.nextInt(CHATTER.length)];
    }

    /** Previously: look at the tile. Pixel now looks forward while running – kept as an empty method. */
    public void lookAt(float dir) {}

    /** For testing: run the game without a screen. */
    int simulate(float seconds, long seed) {
        rnd.setSeed(seed);
        simulating = true;
        long now = 1_000_000L;

        for (float t = 0; t < seconds; t += 1f / 30) {
            now += 33;
            step(1f / 30, now, false, 120);

            if (Float.isNaN(jumpY) || jumpY < 0 || things.size() > 50)
                throw new IllegalStateException("Game state corrupted");
        }
        return stars;
    }

    /** Preview only: scene with weather. */
    void previewWeather(int w) {
        preview(Emote.NONE, false);
        setWeather(w);
        speech = null;

        if (w == RAIN) {
            Thing pd = new Thing(5, HERO_X + 4, 0);
            pd.len = 7;
            things.add(pd);

            for (int k = 0; k < 6; k++)
                splashes.add(new float[]{HERO_X + 3 + k * 1.6f, 0.6f + (k % 3) * 0.8f, 0, 0, 0.2f});

            jumpY = 0;
        } else if (w == SUN) {
            for (int k = 0; k < 3; k++)
                splashes.add(new float[]{HERO_X + (k == 1 ? 13 : 0.5f), jumpY + 10 + k, 0, 0, 0.3f});
        }

        invalidate();
    }

    /** Preview only: Pixel has just been hit by the car. */
    void previewHit() {
        preview(Emote.NONE, false);
        hitTimer = 0.6f;
        speech = "IIIIIH!";
        speechStart = SystemClock.uptimeMillis();
        carX = HERO_X - 16;
        jumpY = 2;
        invalidate();
    }

    /** Preview only: fixed scene. */
    void preview(Emote e, boolean night) {
        forceNight = night;
        emote = e;
        emoteOn = e != Emote.NONE;
        emoteStart = SystemClock.uptimeMillis();

        things.clear();
        things.add(new Thing(1, HERO_X + 20, 0));
        things.add(new Thing(3, HERO_X + 32, 16));
        things.add(new Thing(0, HERO_X + 44, 0));
        things.add(new Thing(2, HERO_X + 62, 0));

        Thing pf = new Thing(4, HERO_X + 26, 6);
        pf.len = 14;
        things.add(pf);

        jumpY = 6;
        stars = 7;
        level = 2;
        puffs.clear();

        for (int k = 0; k < 5; k++)
            puffs.add(new float[]{carX - 0.5f - k * 1.6f, 3.5f + k * 0.6f, k * 0.25f});

        if (e == Emote.HEART) {
            speech = "Let's go!";
            speechStart = SystemClock.uptimeMillis();
        }

        invalidate();
    }

    private boolean night() {
        if (forceNight != null) return forceNight;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 2 && h < 5; // Night rest only from 2 AM to 5 AM
    }

    private void showEmote(Emote e) {
        emote = e;
        emoteStart = SystemClock.uptimeMillis();
        emoteOn = true;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        resume();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) resume();
        else running = false;
    }

    private void resume() {
        running = isAttachedToWindow() && getWindowVisibility() == VISIBLE;
        lastFrame = SystemClock.uptimeMillis(); // Prevents huge jumps after a pause
        if (running) postInvalidateOnAnimation();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int want = Math.round(cell * 120);
        int width = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED
                ? want : Math.min(want, MeasureSpec.getSize(w));
        setMeasuredDimension(width, resolveSize(Math.round(cell * 46), h));
    }

    // --- Game ------------------------------------------------------------------

    private void step(float dt, long now, boolean sleeping, float trackCells) {
        if (now >= nextBlink && !sleeping) {
            blinkUntil = now + 140;
            nextBlink = now + 2500 + rnd.nextInt(3500);
        }

        if (sleeping) {
            manual = false;
            if (!emoteOn || now - emoteStart > 2600) showEmote(Emote.SLEEP);
            return;
        }

        if (now >= nextEmote) {
            showEmote(rnd.nextBoolean() ? Emote.NOTE : Emote.QUESTION);
            nextEmote = now + 20000 + rnd.nextInt(20000);
        }

        if (now >= nextChatter) {
            say(chatterLine());
            nextChatter = now + 25000 + rnd.nextInt(20000);
        }

        if (manual && now - lastInput > MANUAL_TIMEOUT) {
            manual = false;
            say("I'll take over!");
        }

        float speed = SPEED * Math.min(1.5f, 1 + 0.07f * (level - 1));
        if (stumble > 0) speed *= 0.3f;
        currentSpeed = speed;

        stumble = Math.max(0, stumble - dt);
        hitTimer = Math.max(0, hitTimer - dt);
        sprint = Math.max(0, sprint - dt);

        if (startle > 0) startle = Math.max(0, startle - dt);

        if (lookBack > 0) {
            lookBack -= dt;

            if (lookBack <= 0) { // Gets startled after looking behind
                startle = 0.7f;
                sprint = 1.6f;
                showEmote(Emote.BANG);

                if (!airborne) {
                    vy = 16;
                    airborne = true;
                }

                if (rnd.nextInt(3) == 0) {
                    String[] lines = {"Whoa!", "It's following me!", "Faster!", "Help!"};
                    say(lines[rnd.nextInt(lines.length)]);
                }

                if (events != null) events.onStartle();
            }
        } else if (now >= nextLookBack && !airborne && hitTimer == 0 && stumble == 0) {
            lookBack = 0.8f; // Look over the shoulder
            nextLookBack = now + 8000 + rnd.nextInt(9000);
        }

        float dx = speed * dt;
        scroll += dx;

        // Spawn new things at the right edge of the track
        nextSpawn -= dx;

        if (nextSpawn <= 0) {
            int t = rnd.nextInt(20);

            if (t < 3) { // Platform at one of two heights, often with a star above it
                Thing pf = new Thing(4, trackCells, rnd.nextBoolean() ? 6 : 9.5f);
                pf.len = 10 + rnd.nextInt(7);
                things.add(pf);

                if (rnd.nextInt(3) > 0)
                    things.add(new Thing(3, trackCells + pf.len / 2, pf.top() + 6 + rnd.nextInt(3)));

                // Enough distance: after falling from a platform, there must be time to prepare for the next jump
                nextSpawn = pf.len + 24 + rnd.nextInt(12);
            } else {
                int type = t < 10 ? 0 : t < 14 ? 1 : t < 16 ? 2 : 3;
                Thing th = new Thing(type, trackCells, type == 3 ? 14 + rnd.nextInt(5) : 0);
                th.miss = type != 3 && rnd.nextInt(100) < 3; // Very rarely misses the takeoff
                things.add(th);

                if (type != 3) obstaclesSpawned++;
                nextSpawn = 16 + rnd.nextInt(22);
            }
        }

        if (weather == RAIN) {
            nextPuddle -= dx;
            if (nextPuddle <= 0) {
                Thing pd = new Thing(5, trackCells, 0);
                pd.len = 4 + rnd.nextInt(4);
                things.add(pd);
                nextPuddle = 14 + rnd.nextInt(18);
            }
        }

        for (Iterator<Thing> it = things.iterator(); it.hasNext(); ) {
            Thing th = it.next();
            th.x -= dx;

            if (th.x + th.w() < 0 || th.gone) {
                if (!th.gone && th.type <= 2 && events != null && !simulating) {
                    getLocationOnScreen(screen);
                    float groundPx = getHeight() - GROUND_FROM_BOTTOM * cell;
                    events.onLeftBehind(th.type, screen[0] + cell * 1.5f,
                            screen[1] + groundPx - th.h() * cell);
                }
                it.remove();
            }
        }

        float heroL = HERO_X + HERO_L_OFF, heroR = HERO_R;

        // Automatic jumping (only while the player is not controlling the character)
        if (!airborne && !manual) {
            // Obstacles take priority: only jump for stars/platforms if the landing zone is clear
            boolean obstacleSoon = false;

            for (Thing th : things) {
                if (th.type >= 3) continue;
                float gap = th.x - heroR;
                if (floor == 0 && gap > 2.8f && gap < 24f) obstacleSoon = true;
            }

            for (Thing th : things) {
                if (th.type == 5) continue;
                float gap = th.x - heroR;
                boolean window;

                if (th.type == 4) {
                    float rise = th.top() - jumpY;
                    window = !obstacleSoon && rise > 0.5f && rise < 10.5f && gap > 1.2f && gap < 3.2f;
                } else if (th.type == 3) {
                    float rel = th.y - jumpY;
                    window = !obstacleSoon && rel > 2 && rel < 20 && gap > 0.5f && gap < 3f;
                } else {
                    window = floor == 0 && gap > 1.8f && gap < 2.8f && !th.miss;
                }

                if (window) {
                    jump();
                    break;
                }
            }
        }

        // Jump physics with platforms
        if (airborne) {
            float prev = jumpY;
            vy -= GRAVITY * dt;
            jumpY += vy * dt;

            if (vy < 0) {
                for (Thing th : things) {
                    if (th.type != 4) continue;
                    boolean overX = th.x < heroR - 1 && th.x + th.w() > heroL + 1;

                    if (overX && prev >= th.top() - 0.01f && jumpY <= th.top()) {
                        jumpY = th.top();
                        floor = th.top();
                        vy = 0;
                        airborne = false;
                        landings++;
                        if (events != null) events.onLand();
                        break;
                    }
                }
            }

            if (airborne && jumpY <= 0) {
                jumpY = 0;
                floor = 0;
                vy = 0;
                airborne = false;
            }
        } else if (floor > 0) {
            // Still on the platform? Otherwise fall down
            boolean onIt = false;

            for (Thing th : things) {
                if (th.type == 4 && Math.abs(th.top() - floor) < 0.01f
                        && th.x < heroR - 1 && th.x + th.w() > heroL + 1) onIt = true;
            }

            if (!onIt) {
                airborne = true;
                vy = 0;
                floor = 0;
            }
        }

        for (Iterator<float[]> it = splashes.iterator(); it.hasNext(); ) {
            float[] sp = it.next();
            sp[4] += dt;
            sp[3] -= GRAVITY * dt;
            sp[0] += sp[2] * dt - dx;
            sp[1] += sp[3] * dt;
            if (sp[1] < 0 || sp[4] > 1.2f) it.remove();
        }

        if (weather == SUN) {
            sweatTimer -= dt;

            if (sweatTimer <= 0) { // Sweat drops fly off the head
                splashes.add(new float[]{
                        HERO_X + (rnd.nextBoolean() ? 1 : 12),
                        jumpY + 10,
                        (rnd.nextFloat() - 0.5f) * 8,
                        6 + rnd.nextFloat() * 4,
                        0
                });

                sweatTimer = 0.5f + rnd.nextFloat() * 0.7f;

                if (rnd.nextInt(30) == 0)
                    say(rnd.nextBoolean() ? "Phew, it's hot!" : "I'm sweating!");
            }
        }

        stepCar(dt, speed);

        // Collision: obstacle -> stumble, star -> collect
        float feet = jumpY, head = jumpY + 12;

        for (Thing th : things) {
            if (th.type == 4) continue;
            boolean overlapX = th.x < heroR && th.x + th.w() > heroL;

            if (th.type == 5) { // Splash when going through a puddle
                if (overlapX && jumpY < 0.2f && rnd.nextInt(3) == 0) {
                    splashes.add(new float[]{
                            heroL + rnd.nextFloat() * 10,
                            0.3f,
                            (rnd.nextFloat() - 0.7f) * 14,
                            8 + rnd.nextFloat() * 8,
                            0
                    });
                }
                continue;
            }

            if (!overlapX) continue;

            if (th.type == 3) {
                if (th.y < head && th.y + th.h() > feet) {
                    th.gone = true;
                    stars++;
                    showEmote(stars % 10 == 0 ? Emote.HEART : Emote.STAR);
                    if (events != null) events.onStar();

                    int newLevel = 1 + stars / 20;
                    if (newLevel > level) {
                        level = newLevel;
                        say("Level " + level + "!");
                        if (events != null) events.onLevelUp(level);
                    } else if (stars % 5 == 0) {
                        say(rnd.nextBoolean() ? "Awesome!" : stars + " stars!");
                    }
                }
            } else if (!th.hit && feet < th.h() - 0.3f) {
                th.hit = true; // Stumble at most once per obstacle

                if (simulating && stumbleLog.size() < 50)
                    stumbleLog.add("type=" + th.type + " miss=" + th.miss + " air=" + airborne
                            + " floor=" + floor + " jumpY="
                            + String.format(java.util.Locale.ROOT, "%.1f", jumpY)
                            + " vy=" + String.format(java.util.Locale.ROOT, "%.1f", vy));

                stumble = 0.9f;
                stumbles++;
                chasing = rnd.nextInt(100) < 75;
                showEmote(Emote.BANG);
                say(rnd.nextBoolean() ? "Ouch!" : "Oops!");

                if (events != null) events.onBump();
                vy = 14;
                airborne = true; // Small hop when stumbling
            }
        }
    }

    /** Car follows Pixel: gets closer when Pixel stumbles, jumps over obstacles and emits smoke. */
    private void stepCar(float dt, float speed) {
        boolean closing = stumble > 0 && chasing;
        float target = closing ? HERO_X - 14 : HERO_X - CAR_GAP - (sprint > 0 ? 4 : 0);
        carX += (target - carX) * Math.min(1, dt * (closing ? 3f : 1.2f));

        if (!closing) carX = Math.min(carX, HERO_X - 19); // No collision without a stumble
        wheelPhase += speed * dt;

        // Collision: bumper reaches Pixel
        if (closing && hitTimer <= 0 && !carAir && carX + 17 >= HERO_X + 2) {
            hitTimer = 1.0f;
            hits++;
            chasing = false;
            stumble = 0;
            say("IIIIIH!");
            showEmote(Emote.BANG);
            if (events != null) events.onScream();
            vy = 20;
            airborne = true; // Pushed forward
            carX -= 7; // Car bounces back and slows down
        }

        // Obstacle directly in front of the car -> small jump
        if (!carAir) {
            for (Thing th : things) {
                if (th.type >= 3) continue;
                float gap = th.x - (carX + 17);
                if (gap > 0.5f && gap < 2.5f) {
                    carVy = 26;
                    carAir = true;
                    break;
                }
            }
        } else {
            carVy -= GRAVITY * dt;
            carY += carVy * dt;
            if (carY <= 0) {
                carY = 0;
                carVy = 0;
                carAir = false;
            }
        }

        // Smoke clouds from the exhaust (rear left)
        puffTimer -= dt;
        if (puffTimer <= 0) {
            puffs.add(new float[]{carX - 0.5f, carY + 3.5f, 0});
            puffTimer = 0.18f + rnd.nextFloat() * 0.12f;
        }

        for (Iterator<float[]> it = puffs.iterator(); it.hasNext(); ) {
            float[] p = it.next();
            p[2] += dt;
            p[0] -= (speed * 0.35f + 3) * dt;
            p[1] += 2.2f * dt;
            if (p[2] > 1.4f || p[0] < 1) it.remove();
        }
    }

    private void drawCar(Canvas c, float ground, boolean sleeping, long now) {
        float s = cell * 1.05f;
        float x = carX * cell;
        float bounce = carAir || sleeping ? 0 : ((now / 90) % 2 == 0 ? 0 : s * 0.3f);
        float top = ground - CAR.length * s - carY * cell - bounce;

        // Smoke behind the car
        for (float[] p : puffs) {
            float life = p[2] / 1.4f;
            int a = Math.round(90 * (1 - life));
            soft.setColor((a << 24) | 0xC9CCD2);
            float r = s * (0.6f + life * 1.6f);
            float px0 = p[0] * cell;
            float py0 = ground - p[1] * cell - carY * cell;
            rect.set(px0 - r, py0 - r, px0 + r, py0 + r);
            c.drawRect(rect, soft);
        }

        soft.setColor(0x4D000000);

        // Shadow
        rect.set(x + s, ground - s * 0.4f, x + 17 * s, ground + s * 0.5f);
        c.drawOval(rect, soft);

        boolean hubUp = ((int) (wheelPhase * 1.5f)) % 2 == 0;

        for (int r = 0; r < CAR.length; r++) {
            String line = CAR[r];

            for (int k = 0; k < line.length(); k++) {
                char ch = line.charAt(k);
                int col;

                switch (ch) {
                    case 'B': col = 0xFF8FB4FF; break; // Paint in BetterTV blue
                    case 'W': col = 0xFF2E3642; break; // Windows
                    case 'O': col = 0xFFFF8A1F; break; // Decorative stripe
                    case 'K': col = 0xFF1E2024; break; // Tires
                    case 'H': col = hubUp ? 0xFFB3B7BE : 0xFF6C7078; break; // Wheel hub rotates
                    case 'Y': col = sleeping ? 0xFF6C6A55 : 0xFFFFE07A; break; // Headlight
                    case 'R': col = sleeping ? 0xFF5A2A2A : 0xFFFF5A5A; break; // Taillight
                    default: continue;
                }

                paint.setColor(col);
                rect.set(x + k * s, top + r * s, x + (k + 1) * s + 0.5f, top + (r + 1) * s + 0.5f);
                c.drawRect(rect, paint);
            }
        }

        // Headlight beam
        if (!sleeping) {
            soft.setColor(0x22FFE07A);
            rect.set(x + 18 * s, top + 3.5f * s, x + 26 * s, top + 5.5f * s);
            c.drawRect(rect, soft);
            soft.setColor(0x4D000000);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;
        boolean sleeping = night();
        float trackCells = getWidth() / cell;

        if (forceNight == null && frameDelay > 0)
            step(dt, now, sleeping, trackCells);

        float ground = getHeight() - GROUND_FROM_BOTTOM * cell;
        drawBackdrop(canvas, ground);
        drawTrack(canvas, ground, sleeping);

        // Things on the track (visible only within the track)
        for (Thing th : things) {
            if (th.x < 1 || th.x + th.w() > trackCells - 1) continue;
            drawThing(canvas, th, ground);
        }

        drawCar(canvas, ground, sleeping, now);

        // Character
        float t = (now - start) / 1000f;
        float ox = HERO_X * cell;
        float bob = airborne || sleeping ? 0 : (float) Math.abs(Math.sin(t * Math.PI * 3)) * cell * 0.6f;
        float sit = sleeping ? cell * 1.5f : 0;
        float shake = stumble > 0 || hitTimer > 0
                ? (float) Math.sin(t * 60) * cell * (hitTimer > 0 ? 0.8f : 0.5f)
                : startle > 0 ? (float) Math.sin(t * 45) * cell * 0.3f : 0;
        float oy = ground - 12 * cell - jumpY * cell - bob + sit;

        // Shadow (gets smaller when jumping)
        float shadowY = ground - shadowFloor() * cell;
        float sw = 12 * cell * Math.max(0.3f, 1 - (jumpY - shadowFloor()) / 14f);
        rect.set(ox + 7 * cell - sw / 2, shadowY - cell * 0.5f,
                ox + 7 * cell + sw / 2, shadowY + cell * 0.6f);
        canvas.drawOval(rect, soft);

        drawHero(canvas, ox + shake, oy, now, t, sleeping);

        if (weather == RAIN && !sleeping) drawUmbrella(canvas, ox + shake, oy);

        for (float[] sp : splashes) {
            int a = Math.round(220 * Math.max(0, 1 - sp[4] / 1.2f));
            paint.setColor((a << 24) | (weather == SUN ? 0x9FD3FF : 0x8FB4FF));
            float sx = sp[0] * cell, sy = ground - sp[1] * cell;
            float dropW = weather == SUN ? cell * 0.9f : cell * 0.6f;
            float dropH = weather == SUN ? cell * 1.4f : cell * 0.6f;
            rect.set(sx, sy, sx + dropW, sy + dropH);
            canvas.drawRect(rect, paint);
        }

        // Star counter, level and player indicator in pixel text
        float hudY = cell * 1.5f; // Top left, outside the track
        paint.setColor(0xFFFFC24A);
        drawIcon(canvas, STAR, cell * 2.5f, hudY, cell * 0.7f);
        paint.setColor(0xFFD7DAE0);

        if (hudStars != stars) {
            hudStars = stars;
            hudCount = String.valueOf(stars);
        }

        if (hudLevel != level) {
            hudLevel = level;
            hudLevelText = "LV " + level;
        }

        String count = hudCount;
        PixelText.draw(canvas, count, cell * 7f, hudY, cell * 0.5f, paint);
        float hudX = cell * 7f + PixelText.measure(count, cell * 0.5f) + cell * 2.5f;
        paint.setColor(0xFF8FB4FF);
        PixelText.draw(canvas, hudLevelText, hudX, hudY, cell * 0.5f, paint);

        if (manual) {
            paint.setColor(0xFFFF8A1F);
            PixelText.draw(canvas, "YOU'RE PLAYING",
                    getWidth() - cell * 2.5f - PixelText.measure("YOU'RE PLAYING", cell * 0.5f),
                    hudY, cell * 0.5f, paint);
        }

        if (!drawSpeech(canvas, now, ox + 14 * cell, oy - cell * 2f)) {
            drawEmote(canvas, now, ox + 14 * cell + cell * 0.5f, oy - cell * 2.5f);
        }

        if (running && frameDelay > 0)
            postInvalidateDelayed(frameDelay); // Full speed ~30, reduced speed ~20 frames/s
    }

    /** Distant hills moving more slowly (depth). Clouds and other elements are drawn by SkyLayer. */
    private void drawBackdrop(Canvas c, float ground) {
        float left = cell, right = getWidth() - cell;
        // Distant hills (subtle stepped silhouette)
        paint.setColor(0x14FFFFFF);
        float far = scroll * 0.25f;

        for (float x = left; x < right; x += cell) {
            double u = (x / cell + far) / 9.0;
            int hgt = (int) Math.round(3 + 2.2 * Math.sin(u) + 1.3 * Math.sin(u * 2.7 + 1));
            rect.set(x, ground - hgt * cell, x + cell + 0.5f, ground);
            c.drawRect(rect, paint);
        }
    }

    /** Speech bubble with pixel text. @return true if currently speaking */
    private boolean drawSpeech(Canvas c, long now, float x, float y) {
        if (speech == null || (forceNight == null && now - speechStart > 2600)) return false;

        float gc = cell * 0.45f;
        float tw = PixelText.measure(speech, gc), th = 7 * gc;
        float pad = cell * 1.2f;
        float bw = tw + 2 * pad, bh = th + 2 * pad;
        float bx = Math.min(getWidth() - bw - cell, x), by = Math.max(cell * 0.5f, y - bh);

        soft.setColor(BUBBLE);
        rect.set(bx, by, bx + bw, by + bh);
        c.drawRoundRect(rect, cell * 1.6f, cell * 1.6f, soft);
        rect.set(bx + cell, by + bh - cell * 0.2f, bx + cell * 2.2f, by + bh + cell);
        c.drawRect(rect, soft);

        soft.setColor(0x4D000000);
        paint.setColor(0xFF1B2640);
        PixelText.draw(c, speech, bx + pad, by + pad, gc, paint);
        return true;
    }

    // Stone-block track (each block is 2 cells wide): builds on the right and crumbles on the left
    private static final float BLOCK = 2f, BUILD_ZONE = 14f, BREAK_ZONE = 9f;

    /** Pseudo-random value per block (stable, so each stone keeps its own delay). */
    private static float jitter(long i) {
        long h = i * 0x9E3779B97F4A7C15L;
        h ^= (h >>> 31);
        return ((h >>> 11) & 0xFFFF) / 65535f;
    }

    /**
     * Offset of a block at screen position x (in cells): {dy in cells, opacity 0..1}.
     * On the right it falls in from above; on the left it falls away downwards.
     */
    private final float[] bs = new float[2];
    private int hudStars = -1, hudLevel = -1;
    private String hudCount = "0", hudLevelText = "LV 1";

    private float[] blockState(float xCells, float trackCells, long index) {
        float j = jitter(index) * 0.35f;
        float fromRight = (trackCells - 1 - xCells) / BUILD_ZONE - j; // < 1: currently being built
        float fromLeft = (xCells - 1) / BREAK_ZONE - j; // < 1: currently crumbling

        if (fromRight < 1) {
            float p = Math.max(0, fromRight);
            float e = 1 - p;
            bs[0] = -e * e * 12;
            bs[1] = Math.min(1, p * 1.6f);
            return bs;
        }

        if (fromLeft < 1) {
            float p = Math.max(0, fromLeft);
            float e = 1 - p;
            bs[0] = e * e * 9;
            bs[1] = Math.min(1, p * 1.4f);
            return bs;
        }

        bs[0] = 0;
        bs[1] = 1;
        return bs;
    }

    private void drawTrack(Canvas c, float ground, boolean sleeping) {
        float trackCells = getWidth() / cell;
        int[] colors = {0xFFA3A7AE, 0xFF868A92, 0xFF4A4D54, 0xFF3C3E44, 0xFF2E3035};

        // Middle section (fixed stones) drawn in a few passes – only the edges are drawn stone by stone
        float steadyL = 1 + BREAK_ZONE * 1.4f + BLOCK;
        float steadyR = trackCells - 1 - BUILD_ZONE * 1.4f - BLOCK;

        if (steadyR > steadyL) {
            for (int r = 0; r < colors.length; r++) {
                paint.setColor(colors[r]);
                rect.set(steadyL * cell, ground + r * cell,
                        steadyR * cell + 0.5f, ground + (r + 1) * cell + 0.5f);
                c.drawRect(rect, paint);
            }

            if (weather == SNOW) {
                paint.setColor(0xFFF2F5FF);
                rect.set(steadyL * cell, ground - cell * 0.6f,
                        steadyR * cell + 0.5f, ground + cell * 0.3f);
                c.drawRect(rect, paint);
            }

            paint.setColor(0x802E3035);
            float off = -(scroll % BLOCK);

            for (float bx = steadyL + ((off % BLOCK) + BLOCK) % BLOCK; bx < steadyR; bx += BLOCK) {
                rect.set(bx * cell, ground, bx * cell + 1, ground + 2 * cell);
                c.drawRect(rect, paint);
            }
        }

        long first = (long) Math.floor(scroll / BLOCK) - 1;

        for (long i = first; ; i++) {
            float xCells = i * BLOCK - scroll; // Left edge of the block in cells
            if (xCells > trackCells) break;
            if (xCells + BLOCK < 1) continue;

            boolean inSteady = xCells >= steadyL && xCells + BLOCK <= steadyR;
            float[] st = blockState(xCells + BLOCK / 2, trackCells, i);

            if (events != null && forceNight == null && !sleeping
                    && i > lastCrumbled && st[0] > 0 && st[0] < 4 && xCells < BREAK_ZONE) {
                lastCrumbled = i;
                int every = Math.max(3, 12 - 2 * (level - 1)); // Level 1: every 12th stone … level 5 onward: every 4th
                if (i % every == 0) {
                    getLocationOnScreen(screen);
                    events.onCrumble(screen[0] + Math.max(cell, xCells * cell),
                            screen[1] + ground + st[0] * cell, BLOCK * cell * 0.8f, colors[1]);
                }
            }

            if (st[1] <= 0.01f || inSteady) continue;

            float x0 = Math.max(cell, xCells * cell);
            float x1 = Math.min(getWidth() - cell, (xCells + BLOCK) * cell);
            if (x1 <= x0) continue;

            float dy = st[0] * cell;
            int alpha = Math.round(st[1] * 255);

            for (int r = 0; r < colors.length; r++) {
                paint.setColor((alpha << 24) | (colors[r] & 0xFFFFFF));
                rect.set(x0, ground + r * cell + dy,
                        x1 + 0.5f, ground + (r + 1) * cell + 0.5f + dy);
                c.drawRect(rect, paint);
            }

            if (weather == SNOW) {
                paint.setColor((alpha << 24) | 0xF2F5FF);
                rect.set(x0, ground - cell * 0.6f + dy,
                        x1 + 0.5f, ground + cell * 0.3f + dy);
                c.drawRect(rect, paint);
            }

            // Fine joint between the stones + small pebble
            paint.setColor((Math.round(alpha * 0.5f) << 24) | 0x2E3035);
            rect.set(x0, ground + dy, x0 + 1, ground + 2 * cell + dy);
            c.drawRect(rect, paint);

            if (jitter(i * 7 + 3) > 0.6f) {
                paint.setColor((alpha << 24) | 0x767A82);
                px(c, x0 + cell * 0.6f, ground + cell + dy, 0.5f);
            }
        }
    }

    private void drawThing(Canvas c, Thing th, float ground) {
        float x = th.x * cell;

        if (th.type == 5) { // Puddle on the track
            float w = th.w() * cell;
            paint.setColor(0xFF3F5677);
            rect.set(x, ground - cell * 0.1f, x + w, ground + cell * 0.6f);
            c.drawRect(rect, paint);
            paint.setColor(0xFF6E8DB8);
            rect.set(x + cell, ground, x + w - cell * 1.5f, ground + cell * 0.25f);
            c.drawRect(rect, paint);
            return;
        }

        if (th.type == 4) { // Floating platform in the style of the track
            float top = ground - th.top() * cell, w = th.w() * cell;
            paint.setColor(0x33000000);
            rect.set(x + cell, top + 2 * cell, x + w - cell, top + 2.6f * cell);
            c.drawRect(rect, paint);
            paint.setColor(0xFFA3A7AE);
            rect.set(x, top, x + w, top + cell * 0.6f);
            c.drawRect(rect, paint);
            paint.setColor(0xFF868A92);
            rect.set(x, top + cell * 0.6f, x + w, top + cell * 1.1f);
            c.drawRect(rect, paint);
            paint.setColor(0xFF4A4D54);
            rect.set(x + cell * 0.5f, top + cell * 1.1f, x + w - cell * 0.5f, top + cell * 1.5f);
            c.drawRect(rect, paint);

            if (weather == SNOW) {
                paint.setColor(0xFFF2F5FF);
                rect.set(x, top - cell * 0.5f, x + w, top + cell * 0.2f);
                c.drawRect(rect, paint);
            }
            return;
        }

        if (th.type == 3) {
            float bobS = (float) Math.sin((SystemClock.uptimeMillis() - start) / 300.0 + th.x) * cell * 0.4f;
            paint.setColor(0xFFFFC24A);
            drawIcon(c, STAR, x, ground - (th.y + th.h()) * cell + bobS, cell * 0.8f);
            return;
        }

        float[] st = blockState(th.x + th.w() / 2, getWidth() / cell,
                (long) Math.floor((th.x + scroll) / BLOCK));
        ground += st[0] * cell;

        float w = th.w() * cell, h = th.h() * cell, top = ground - h;

        if (th.type == 1) { // Crate
            paint.setColor(0xFFC98A4B);
            rect.set(x, top, x + w, ground);
            c.drawRect(rect, paint);
            paint.setColor(0xFF9C6534);
            rect.set(x, top, x + w, top + cell * 0.5f);
            c.drawRect(rect, paint);
            rect.set(x + w / 2 - cell * 0.25f, top, x + w / 2 + cell * 0.25f, ground);
            c.drawRect(rect, paint);
        } else { // Stone / block
            paint.setColor(0xFF6C7078);
            rect.set(x, top, x + w, ground);
            c.drawRect(rect, paint);
            paint.setColor(0xFF8E929A);
            rect.set(x, top, x + w - cell, top + cell);
            c.drawRect(rect, paint);
            paint.setColor(0xFF4F5259);
            rect.set(x + w - cell, top + cell, x + w, ground);
            c.drawRect(rect, paint);
        }

        if (weather == SNOW) {
            paint.setColor(0xFFF2F5FF);
            rect.set(x - cell * 0.2f, top - cell * 0.6f,
                    x + w + cell * 0.2f, top + cell * 0.2f);
            c.drawRect(rect, paint);
        }
    }

    private void drawHero(Canvas c, float ox, float oy, long now, float t, boolean sleeping) {
        for (int row = 0; row < BODY.length; row++) {
            String line = BODY[row];

            for (int col = 0; col < line.length(); col++) {
                char ch = line.charAt(col);
                if (ch == '.') continue;

                boolean red = hitTimer > 0 && ((now / 110) % 2 == 0); // Flashes red after a collision
                paint.setColor(ch == 'A' ? (row == 0 ? 0xFFFFC07A : SHADOW)
                        : ch == 'H' ? (red ? 0xFFFF8080 : HIGHLIGHT)
                        : ch == 'S' ? (red ? 0xFFB82E2E : SHADOW)
                        : (red ? 0xFFE84545 : BODY_COLOR));
                px(c, ox + col * cell, oy + row * cell);
            }
        }

        // Legs: alternate while running, tucked up in the air, seated while sleeping
        paint.setColor(SHADOW);
        float ly = oy + 10 * cell;

        if (sleeping) {
            px(c, ox + 2 * cell, ly - cell * 0.5f);
            px(c, ox + 11 * cell, ly - cell * 0.5f);
        } else if (airborne) {
            px(c, ox + 3 * cell, ly);
            px(c, ox + 4 * cell, ly);
            px(c, ox + 9 * cell, ly);
            px(c, ox + 10 * cell, ly);
        } else {
            boolean a = ((now / (sprint > 0 ? 70 : 120)) % 2) == 0;
            px(c, ox + (a ? 2 : 3) * cell, ly);
            px(c, ox + (a ? 2 : 3) * cell, ly + cell);
            px(c, ox + (a ? 10 : 9) * cell, ly);
            px(c, ox + (a ? 11 : 10) * cell, ly + cell);
        }

        // Arms swing while running
        boolean swing = !sleeping && ((now / 160) % 2 == 0);
        px(c, ox, oy + (swing ? 5 : 6) * cell);
        px(c, ox + 13 * cell, oy + (swing ? 6 : 5) * cell);

        // Antenna tip glows
        int glow = (int) Math.round(140 + 115 * (0.5 + 0.5 * Math.sin(t * 3)));
        soft.setColor((glow << 24) | 0xFFD27A);
        rect.set(ox + 6 * cell - cell * 0.3f, oy - cell * 1.3f,
                ox + 7 * cell + cell * 0.3f, oy - cell * 0.1f);
        c.drawOval(rect, soft);
        soft.setColor(0x4D000000);

        // Eyes (looking forward), mouth, cheeks
        boolean scared = hitTimer > 0 || startle > 0;
        boolean back = lookBack > 0 && !scared;
        boolean closed = !scared && (sleeping || now < blinkUntil);
        float ey = oy + 5 * cell;

        for (int eye = 0; eye < 2; eye++) {
            float ex = ox + (eye == 0 ? (back ? 2 : 4) : (back ? 8 : 10)) * cell;
            paint.setColor(INK);

            if (scared) {
                // Wide open: white eye with a tiny pupil
                rect.set(ex - cell * 0.3f, ey - cell * 0.4f,
                        ex + cell * 2.3f, ey + cell * 2.2f);
                c.drawRect(rect, paint);
                paint.setColor(0xFFFFFFFF);
                rect.set(ex, ey - cell * 0.1f, ex + cell * 2f, ey + cell * 1.9f);
                c.drawRect(rect, paint);
                paint.setColor(INK);
                rect.set(ex + cell * 0.7f, ey + cell * 0.6f,
                        ex + cell * 1.3f, ey + cell * 1.2f);
                c.drawRect(rect, paint);
            } else if (closed) {
                rect.set(ex, ey + cell, ex + 2 * cell, ey + cell * 1.5f);
                c.drawRect(rect, paint);
            } else {
                rect.set(ex, ey, ex + 2 * cell, ey + 2 * cell);
                c.drawRect(rect, paint);
                paint.setColor(0xFFFFFFFF);
                float hx = back ? ex + cell * 0.2f : ex + cell; // Highlight shows the looking direction
                rect.set(hx, ey + cell * 0.25f, hx + cell * 0.6f, ey + cell * 0.85f);
                c.drawRect(rect, paint);
            }
        }

        paint.setColor(INK);
        float my = oy + 8 * cell;

        if (hitTimer > 0) {
            // Wide-open screaming mouth with tongue
            rect.set(ox + 5.5f * cell, my - cell * 0.6f,
                    ox + 9.5f * cell, my + cell * 2.2f);
            c.drawRect(rect, paint);
            paint.setColor(0xFFE84545);
            rect.set(ox + 6.5f * cell, my + cell * 1.2f,
                    ox + 8.5f * cell, my + cell * 2.2f);
            c.drawRect(rect, paint);
            paint.setColor(INK);
        } else if (startle > 0) {
            rect.set(ox + 6.8f * cell, my - cell * 0.2f,
                    ox + 8.2f * cell, my + cell * 1.2f);
            c.drawRect(rect, paint);
        } else if (stumble > 0 || (emote == Emote.BANG && emoteActive(now))) {
            rect.set(ox + 7 * cell, my - cell * 0.2f,
                    ox + 8.5f * cell, my + cell);
            c.drawRect(rect, paint);
        } else if (!sleeping) {
            px(c, ox + 6 * cell, my - cell * 0.4f, 0.5f);
            rect.set(ox + 6.5f * cell, my, ox + 9.5f * cell, my + cell * 0.5f);
            c.drawRect(rect, paint);
            px(c, ox + 9.5f * cell, my - cell * 0.4f, 0.5f);
        }

        soft.setColor(0x55FF5A5A);
        rect.set(ox + 2.4f * cell, ey + 2.4f * cell,
                ox + 3.6f * cell, ey + 3f * cell);
        c.drawOval(rect, soft);
        rect.set(ox + 11.6f * cell, ey + 2.4f * cell,
                ox + 12.8f * cell, ey + 3f * cell);
        c.drawOval(rect, soft);
        soft.setColor(0x4D000000);
    }

    // Umbrella (original pixel art): blue-and-white stripes, handle reaching the hand
    private static final String[] UMBRELLA = {
            ".....WBBW.....",
            "...BBWBBWBB...",
            "..BBBWBBWBBB..",
            ".BBBBWBBWBBBB.",
            "BBBBBWBBWBBBBB",
            "B.B.B.WW.B.B.B",
    };

    private void drawUmbrella(Canvas c, float ox, float oy) {
        float s = cell, top = oy - 9 * cell;
        float ux = ox + 1 * cell;

        for (int r = 0; r < UMBRELLA.length; r++) {
            for (int k = 0; k < UMBRELLA[r].length(); k++) {
                char ch = UMBRELLA[r].charAt(k);
                if (ch == '.') continue;
                paint.setColor(ch == 'W' ? 0xFFE8EEFF : 0xFF8FB4FF);
                rect.set(ux + k * s, top + r * s,
                        ux + (k + 1) * s + 0.5f, top + (r + 1) * s + 0.5f);
                c.drawRect(rect, paint);
            }
        }

        paint.setColor(0xFF2E3642); // Handle reaching the hand
        rect.set(ux + 7.5f * s, top + 6 * s, ux + 8.2f * s, oy + 6 * cell);
        c.drawRect(rect, paint);
        rect.set(ux + 8.2f * s, oy + 5.5f * cell, ux + 9 * s, oy + 6.2f * cell);
        c.drawRect(rect, paint);
    }

    /** Highest surface underneath the character (for the shadow). */
    private float shadowFloor() {
        float best = 0, heroL = HERO_X + HERO_L_OFF;

        for (Thing th : things) {
            if (th.type == 4 && th.top() <= jumpY + 0.01f
                    && th.x < HERO_R - 1 && th.x + th.w() > heroL + 1)
                best = Math.max(best, th.top());
        }

        return best;
    }

    private boolean emoteActive(long now) {
        return emote != Emote.NONE && emoteOn
                && (forceNight != null || now - emoteStart < 2200);
    }

    private void drawEmote(Canvas c, long now, float x, float y) {
        if (!emoteActive(now)) return;

        float p = forceNight != null ? 0.5f : (now - emoteStart) / 2200f;
        float rise = Math.min(1f, p * 5) * cell * 2;
        int alpha = p < 0.12f ? Math.round(p / 0.12f * 255)
                : p > 0.85f ? Math.round((1 - p) / 0.15f * 255) : 255;

        String[] icon = EMOTE_ICONS[emote.ordinal()];
        float ic = cell * 0.8f;
        float bw = 10 * ic, bh = 10 * ic;
        float bx = x - bw / 2, by = y - bh - rise;

        soft.setColor((alpha << 24) | (BUBBLE & 0xFFFFFF));
        rect.set(bx, by, bx + bw, by + bh);
        c.drawRoundRect(rect, ic * 2.5f, ic * 2.5f, soft);
        rect.set(bx + ic, by + bh - ic * 0.2f,
                bx + ic * 2.4f, by + bh + ic * 1.2f);
        c.drawRect(rect, soft);

        soft.setColor(0x4D000000);
        paint.setColor((alpha << 24) | (EMOTE_COLORS[emote.ordinal()] & 0xFFFFFF));
        drawIcon(c, icon, bx + ic * 1.5f,
                by + ic * 1.5f + (7 - icon.length) * ic / 2f, ic);
    }

    private void drawIcon(Canvas c, String[] icon, float x, float y, float size) {
        for (int r = 0; r < icon.length; r++) {
            for (int col = 0; col < icon[r].length(); col++) {
                if (icon[r].charAt(col) != 'X') continue;
                rect.set(x + col * size, y + r * size,
                        x + (col + 1) * size, y + (r + 1) * size);
                c.drawRect(rect, paint);
            }
        }
    }

    private void px(Canvas c, float x, float y) { px(c, x, y, 1f); }

    private void px(Canvas c, float x, float y, float size) {
        rect.set(Math.round(x), Math.round(y),
                Math.round(x + cell * size) + 0.5f,
                Math.round(y + cell * size) + 0.5f);
        c.drawRect(rect, paint);
    }
}
