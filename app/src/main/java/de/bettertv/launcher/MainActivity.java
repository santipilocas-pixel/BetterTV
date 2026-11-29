package de.bettertv.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Home screen: wallpaper, clock, weather and a glass dock with the most important apps,
 * plus "All apps" and "Settings". Everything else stays out of sight.
 */
public class MainActivity extends Activity implements TileAdapter.Listener {

    private static final long WEATHER_REFRESH_MS = 30 * 60 * 1000L;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable weatherTick = new Runnable() {
        @Override public void run() {
            refreshWeather();
            main.postDelayed(this, WEATHER_REFRESH_MS);
        }
    };

    private Prefs prefs;
    private TileAdapter adapter;
    private RecyclerView dockList;
    private TextView dockLabel;
    private TextView dockEmpty;
    private TextView weatherTemp;
    private TextView weatherText;
    private String focusKey;

    private boolean abend;
    private TextView greeting;
    private PixelText pixelClock, pixelDate, pixelWeather;
    private View continueButton;
    private Mascot mascot;
    private SoundFx sound;
    private HelperLayer helper;
    private TextView continueLabel;
    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            updateClock();
            main.postDelayed(this, 1000);
        }
    };

    private static final String KEY_ALL = "btv:all";
    private static final String KEY_SETTINGS = "btv:settings";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        abend = "abend".equals(prefs.design());
        setContentView(abend ? R.layout.activity_main_abend : R.layout.activity_main);
        dockList = findViewById(R.id.dock_list);
        dockList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        dockList.setItemAnimator(null);

        if (abend) setupAbend(); else setupGlass();

        View root = findViewById(R.id.root);
        root.post(this::applyWallpaper);

        if (prefs.firstRun()) Toast.makeText(this, R.string.hint, Toast.LENGTH_LONG).show();
        de.bettertv.launcher.remote.RemoteService.start(this);
    }

    private void setupGlass() {
        weatherTemp = findViewById(R.id.weather_temp);
        weatherText = findViewById(R.id.weather_text);
        dockLabel = findViewById(R.id.dock_label);
        dockEmpty = findViewById(R.id.dock_empty);
        View allApps = findViewById(R.id.all_apps_button);
        View settings = findViewById(R.id.settings_button);
        allApps.setOnClickListener(v -> startActivity(new Intent(this, AppsActivity.class)));
        settings.setOnClickListener(v -> showSettings());
        allApps.setOnFocusChangeListener((v, f) -> { if (f) dockLabel.setText(R.string.all_apps); });
        settings.setOnFocusChangeListener((v, f) -> { if (f) dockLabel.setText(R.string.settings); });
        adapter = new TileAdapter(this, R.layout.item_dock, 1.15f, false);
        adapter.setIconStyle(prefs.iconStyle());
        dockList.setAdapter(adapter);
    }

    private void setupAbend() {
        greeting = findViewById(R.id.greeting);
        greeting.setTypeface(Fonts.rounded(this));
        pixelClock = findViewById(R.id.pixel_clock);
        pixelDate = findViewById(R.id.pixel_date);
        pixelWeather = findViewById(R.id.pixel_weather);
        mascot = findViewById(R.id.mascot);
        sound = new SoundFx(this);
        sound.setEnabled(prefs.soundOn());
        mascot.setEvents(new Mascot.Events() {
            @Override public void onJump() { sound.jump(); }
            @Override public void onStar() { sound.star(); }
            @Override public void onBump() { sound.bump(); }
            @Override public void onLand() { sound.land(); }
            @Override public void onLevelUp(int level) { sound.levelUp(); }
            @Override public void onTalk(String text) { if (!text.startsWith("IIII")) sound.talk(text); }
            @Override public void onScream() { sound.scream(); }
            @Override public void onStartle() { sound.startle(); }
            @Override public void onCrumble(float x, float y, float size, int color) { helper.addPiece(0, x, y); }
            @Override public void onLeftBehind(int type, float x, float y) { helper.addPiece(type + 1, x, y); }
        });
        continueButton = findViewById(R.id.continue_button);
        continueLabel = findViewById(R.id.continue_label);
        continueLabel.setTypeface(Fonts.rounded(this));
        applyPillStyle();
        continueButton.setOnFocusChangeListener((v, f) -> AbendTile.focus(v, f));
        continueButton.setOnClickListener(v -> {
            for (AppEntry e : AppLoader.load(this, prefs)) {
                if (e.packageName.equals(prefs.lastLaunched())) { AppMenu.open(this, e); return; }
            }
        });
        adapter = new TileAdapter(this, R.layout.item_tile_abend, 1.06f, false, true);
        adapter.setIconStyle(prefs.iconStyle());
        dockList.setAdapter(adapter);
        helper = findViewById(R.id.helper);
        dayPanel = findViewById(R.id.day_panel);
        DayPanel.style(dayPanel);
        prefs.raw().registerOnSharedPreferenceChangeListener(calendarChanged);
        applyAnimations();
        applyGameWeather();
        helper.attach(mascot, dockList, new HelperLayer.Events() {
            @Override public void onSuck() { sound.suck(); }
            @Override public void onCrunch() { sound.crunch(); }
            @Override public void onNapOver() { if (!mascot.isSleeping()) mascot.say("Wake up, Schluck!"); }
        });
    }

    /** Animation level: full / reduced (sky stands still, fewer frames) / off (still image). */
    private void applyAnimations() {
        if (!abend) return;
        String mode = prefs.animations();
        int delay = "aus".equals(mode) ? 0 : "sparsam".equals(mode) ? 50 : 33;
        mascot.setFrameDelay(delay);
        helper.setFrameDelay(delay);
        ((SkyLayer) findViewById(R.id.sky)).setAnimated("voll".equals(mode));
        if (sound != null) {
            if (delay == 0 || mascot.isSleeping()) sound.stopEngine(); else sound.startEngine();
        }
    }

    private int lastWeatherCode = -1;

    private String gameWeatherLabel() {
        switch (prefs.gameWeather()) {
            case "regen": return "Rain";
            case "schnee": return "Snow";
            case "sonne": return "Sun";
            case "aus": return "Off";
            default: return "Real";
        }
    }

    /** Real weather (WMO code) or the choice in Settings -> Weather in game. */
    private void applyGameWeather() {
        if (!abend || mascot == null) return;
        String mode = prefs.gameWeather();
        int w;
        switch (mode) {
            case "regen": w = Mascot.RAIN; break;
            case "schnee": w = Mascot.SNOW; break;
            case "sonne": w = Mascot.SUN; break;
            case "aus": w = Mascot.CLEAR; break;
            default: w = gameWeatherFor(lastWeatherCode, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY));
        }
        mascot.setWeather(w);
        ((SkyLayer) findViewById(R.id.sky)).setWeather(w);
        helper.setWeather(w);
    }

    /** WMO weather code -> game weather (sun only during the day). */
    static int gameWeatherFor(int code, int hour) {
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82) || code >= 95) return Mascot.RAIN;
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return Mascot.SNOW;
        if ((code == 0 || code == 1) && hour >= 8 && hour < 19) return Mascot.SUN;
        return Mascot.CLEAR;
    }

    private void chooseGameWeather() {
        String current = prefs.gameWeather();
        Sheet sheet = new Sheet(this, "Weather in game");
        String[][] options = {{"echt", "Real (like outside)"}, {"regen", "Rain"}, {"schnee", "Snow"}, {"sonne", "Sun"}, {"aus", "Off"}};
        for (String[] o : options) {
            Runnable pick = () -> { prefs.setGameWeather(o[0]); applyGameWeather(); };
            if (o[0].equals(current)) sheet.primary("✓  " + o[1], pick); else sheet.button(o[1], pick);
        }
        sheet.button("Cancel", null).show();
    }

    private void chooseAnimations() {
        String current = prefs.animations();
        Sheet sheet = new Sheet(this, "Animations");
        String[][] options = {{"voll", "Full"}, {"sparsam", "Reduced (easier on older TVs)"}, {"aus", "Off (still image)"}};
        for (String[] o : options) {
            Runnable pick = () -> { prefs.setAnimations(o[0]); applyAnimations(); };
            if (o[0].equals(current)) sheet.primary("✓  " + o[1], pick); else sheet.button(o[1], pick);
        }
        sheet.button("Cancel", null).show();
    }

    /** "Continue with" button in the style of the tiles (outline only for glass icons). */
    private void applyPillStyle() {
        float d = getResources().getDisplayMetrics().density;
        boolean glass = IconStyle.freeStanding(prefs.iconStyle()); // no tile -> button with outline only
        continueButton.setBackground(new AbendTile(d, -1, glass));
        continueLabel.setTextColor(glass ? 0xFFFFFFFF : AbendTile.INK);
        ((TextView) findViewById(R.id.continue_caption)).setTextColor(glass ? 0xFFA9ADB5 : AbendTile.INK_SOFT);
    }

    /** Greeting by time of day, second line with an orange last word. */
    static CharSequence greetingFor(int hour) {
        String first = hour >= 5 && hour < 11 ? "Good morning." : hour < 17 && hour >= 11 ? "Good afternoon."
                : hour < 22 && hour >= 17 ? "Good evening." : "Good night.";
        String second = hour >= 22 || hour < 5 ? "Another episode?" : "What's on today?";
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(first + "\n" + second);
        int lastWord = sb.toString().lastIndexOf(' ') + 1;
        sb.setSpan(new android.text.style.ForegroundColorSpan(AbendTile.ORANGE), lastWord, sb.length(), 0);
        sb.setSpan(new android.text.style.ForegroundColorSpan(0xFF8FB4FF), 0, first.length(), 0); // like the date
        return sb;
    }

    private void updateClock() {
        if (!abend) return;
        java.util.Calendar now = java.util.Calendar.getInstance();
        pixelClock.setText(String.format(java.util.Locale.ENGLISH, "%02d:%02d",
                now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE)));
        pixelClock.tick();
        pixelDate.setText(new java.text.SimpleDateFormat("EEEE, MMMM d", java.util.Locale.ENGLISH).format(now.getTime()));
        greeting.setText(greetingFor(now.get(java.util.Calendar.HOUR_OF_DAY)));
        if (now.get(java.util.Calendar.SECOND) == 0) updateDay(false);
        if (sound != null && now.get(java.util.Calendar.SECOND) == 0) {
            sound.startMusic(mascot.isSleeping());
            if (mascot.isSleeping() || mascot.isPaused()) sound.stopEngine(); else sound.startEngine();
        }
    }

    private void applyWallpaper() {
        View root = findViewById(R.id.root);
        if (root.getWidth() == 0) return;
        ImageView wall = findViewById(R.id.wallpaper);
        if (abend) {
            wall.setImageDrawable(null);
            wall.setBackground(AbendBackground.create(this));
            return;
        }
        Wallpaper.Images img = Wallpaper.load(this, root.getWidth(), root.getHeight());
        wall.setImageBitmap(img.full);
        ((GlassLayout) findViewById(R.id.dock)).setBackdrop(img.blurred,
                (float) root.getWidth() / img.blurred.getWidth());
    }

    @Override
    protected void onResume() {
        super.onResume();
        reloadDock();
        if (!abend) findViewById(R.id.root).post(this::applyWallpaper); // in case a new image was placed
        main.removeCallbacks(weatherTick);
        main.post(weatherTick);
        main.removeCallbacks(clockTick);
        if (abend) { main.post(clockTick); updateDay(false); }
        if (sound != null) {
            sound.startMusic(mascot.isSleeping());
            if (mascot.isSleeping() || mascot.isPaused()) sound.stopEngine(); else sound.startEngine();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(weatherTick);
        main.removeCallbacks(clockTick);
        if (sound != null) { sound.pauseMusic(); sound.stopEngine(); } // peace and quiet for Netflix & co.
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
        prefs.raw().unregisterOnSharedPreferenceChangeListener(calendarChanged);
        if (sound != null) sound.release();
    }

    /** Back stays on the home screen; number keys 1-9 start the apps in the dock. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) { focusKey = null; focusDock(0); }
            return true;
        }
        // Color keys (rarely needed otherwise) and 0: play yourself / jump
        boolean colorKey = code == KeyEvent.KEYCODE_PROG_RED || code == KeyEvent.KEYCODE_PROG_GREEN
                || code == KeyEvent.KEYCODE_PROG_YELLOW || code == KeyEvent.KEYCODE_PROG_BLUE || code == KeyEvent.KEYCODE_0;
        if (colorKey && mascot != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) mascot.playerJump();
            return true;
        }
        if (code >= KeyEvent.KEYCODE_1 && code <= KeyEvent.KEYCODE_9) {
            if (event.getAction() == KeyEvent.ACTION_UP) launchNumber(code - KeyEvent.KEYCODE_1);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void launchNumber(int index) {
        List<AppEntry> dock = AppLoader.dock(AppLoader.load(this, prefs));
        if (index < dock.size()) {
            focusKey = dock.get(index).key;
            AppMenu.open(this, dock.get(index));
        }
    }

    // --- Dock ---------------------------------------------------------------

    private void reloadDock() {
        View focused = getCurrentFocus();
        if (focused != null && focused.getTag() instanceof String) focusKey = (String) focused.getTag();
        List<AppEntry> all = AppLoader.load(this, prefs);
        List<AppEntry> dock = AppLoader.dock(all);
        if (abend) {
            // "All apps" and "Settings" as the last tiles
            float dens = getResources().getDisplayMetrics().density;
            dock.add(new AppEntry(KEY_ALL, getString(R.string.all_apps), "", null,
                    new GlassGlyph(getResources().getDrawable(R.drawable.ic_apps), dens), null, false));
            dock.add(new AppEntry(KEY_SETTINGS, getString(R.string.settings), "", null,
                    new GlassGlyph(getResources().getDrawable(R.drawable.ic_settings), dens), null, false));
            AppEntry last = null;
            for (AppEntry e : all) if (e.packageName.equals(prefs.lastLaunched())) last = e;
            continueButton.setVisibility(last == null ? View.GONE : View.VISIBLE);
            if (last != null) continueLabel.setText(last.label);
            adapter.submit(dock);
        } else {
            adapter.submit(dock);
            dockEmpty.setVisibility(dock.isEmpty() ? View.VISIBLE : View.GONE);
            dockList.setVisibility(dock.isEmpty() ? View.GONE : View.VISIBLE);
            if (dock.isEmpty()) {
                findViewById(R.id.all_apps_button).requestFocus();
                return;
            }
        }
        focusDock(focusKey == null ? 0 : Math.max(0, adapter.indexOf(focusKey)));
    }

    private void focusDock(int pos) {
        if (adapter.getItemCount() == 0) return;
        dockList.scrollToPosition(pos);
        dockList.post(() -> {
            RecyclerView.ViewHolder h = dockList.findViewHolderForAdapterPosition(pos);
            if (h != null) h.itemView.findViewById(R.id.card).requestFocus();
        });
    }

    @Override
    public void onFocus(AppEntry entry) {
        if (dockLabel != null) dockLabel.setText(entry.label);
        if (abend) {
            dockList.smoothScrollToPosition(Math.max(0, adapter.indexOf(entry.key)));
            // Mascot looks at the selected tile
            View f = getCurrentFocus();
            if (f != null && mascot != null) {
                int[] a = new int[2], b = new int[2];
                f.getLocationOnScreen(a);
                mascot.getLocationOnScreen(b);
                float dx = (a[0] + f.getWidth() / 2f) - (b[0] + mascot.getWidth() / 2f);
                mascot.lookAt(Math.abs(dx) < f.getWidth() / 2f ? 0 : Math.signum(dx));
            }
        }
    }

    @Override
    public void onOpen(AppEntry entry) {
        focusKey = entry.key;
        if (KEY_ALL.equals(entry.key)) { startActivity(new Intent(this, AppsActivity.class)); return; }
        if (KEY_SETTINGS.equals(entry.key)) { showSettings(); return; }
        if (mascot != null) mascot.cheer();
        AppMenu.open(this, entry);
    }

    @Override
    public void onMenu(AppEntry entry) {
        focusKey = entry.key;
        if (entry.launchIntent == null) { onOpen(entry); return; }
        AppMenu.show(this, prefs, entry, this::reloadDock);
    }

    // --- Settings -----------------------------------------------------------

    private void showSettings() {
        String city = prefs.city().isEmpty() ? "not set" : prefs.city();
        new Sheet(this, getString(R.string.settings))
                .button("Design: " + (abend ? "Evening" : "Glass (wallpaper)"), this::chooseDesign)
                .button("Animations: " + ("aus".equals(prefs.animations()) ? "Off" : "sparsam".equals(prefs.animations()) ? "Reduced" : "Full"), this::chooseAnimations)
                .button("Weather in game: " + gameWeatherLabel(), this::chooseGameWeather)
                .button("Music & sounds: " + (prefs.soundOn() ? "on" : "off") + " – toggle", () -> {
                    prefs.setSoundOn(!prefs.soundOn());
                    if (sound != null) {
                        sound.setEnabled(prefs.soundOn());
                        sound.startMusic(mascot != null && mascot.isSleeping());
                        if (prefs.soundOn() && mascot != null && !mascot.isSleeping() && !mascot.isPaused()) sound.startEngine();
                    }
                })
                .button("App icons: " + IconStyle.label(prefs.iconStyle()), this::chooseIconStyle)
                .button("Weather location: " + city, this::askCity)
                .button("Daily overview: " + overviewLabel(prefs.overview()), this::chooseOverview)
                .button("Phone remote", this::showRemoteInfo)
                .button("Wallpaper", this::showWallpaperInfo)
                .button("Hidden apps (" + prefs.hidden().size() + ")", this::showHidden)
                .button("Android settings", () -> AppMenu.tryStart(this, new Intent(Settings.ACTION_SETTINGS)))
                .button("Default home screen", () -> {
                    if (!AppMenu.tryStart(this, new Intent(Settings.ACTION_HOME_SETTINGS))) {
                        Toast.makeText(this, "On this device, use the setup script (see the guide)",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .button("Done", null)
                .show();
    }

    private void showHidden() {
        Set<String> hidden = prefs.hidden();
        if (hidden.isEmpty()) {
            Toast.makeText(this, "No hidden apps", Toast.LENGTH_SHORT).show();
            return;
        }
        Map<String, String> all = AppLoader.allLabels(this);
        Sheet sheet = new Sheet(this, "Show again");
        for (String key : hidden) {
            String label = all.get(key);
            sheet.button(label != null ? label : key + " (uninstalled)", () -> {
                Set<String> h = prefs.hidden();
                h.remove(key);
                prefs.setHidden(h);
                reloadDock();
            });
        }
        sheet.button("Cancel", null).show();
    }

    /** All designs at a glance, the active one is marked. */
    private void chooseDesign() {
        String current = prefs.design();
        Sheet sheet = new Sheet(this, "Choose design");
        String[][] options = {{"abend", "Evening (greeting, pixels, tiles)"}, {"glas", "Glass (wallpaper, glass dock)"}};
        for (String[] o : options) {
            Runnable pick = () -> { if (!o[0].equals(prefs.design())) { prefs.setDesign(o[0]); recreate(); } };
            if (o[0].equals(current)) sheet.primary("✓  " + o[1], pick); else sheet.button(o[1], pick);
        }
        sheet.button("Cancel", null).show();
    }

    /** All icon styles at a glance, the active one is marked. */
    private void chooseIconStyle() {
        String current = prefs.iconStyle();
        Sheet sheet = new Sheet(this, "Choose app icons");
        for (String style : IconStyle.ALL) {
            Runnable pick = () -> {
                prefs.setIconStyle(style);
                adapter.setIconStyle(style);
                if (abend) applyPillStyle();
            };
            String label = IconStyle.label(style);
            if (style.equals(current)) sheet.primary("✓  " + label, pick); else sheet.button(label, pick);
        }
        sheet.button("Cancel", null).show();
    }

    private void showRemoteInfo() {
        String url = de.bettertv.launcher.remote.RemoteService.url();
        int paired = de.bettertv.launcher.remote.RemoteService.pairedCount(this);
        Sheet sheet = new Sheet(this, "Phone remote")
                .message(url == null ? "Remote not active – no network connection or no free port."
                        : "Open on your phone, on the same Wi-Fi:\n\n" + url
                        + "\n\nThe pairing PIN will then appear here on the TV."
                        + (paired > 0 ? "\n\nPaired: " + paired + (paired == 1 ? " device" : " devices") : ""));
        if (paired > 0) {
            sheet.button("Disconnect all phones", () -> {
                de.bettertv.launcher.remote.RemoteService.unpairAll(this);
                Toast.makeText(this, "Disconnected", Toast.LENGTH_SHORT).show();
            });
        }
        sheet.button("Done", null).show();
    }

    private void showWallpaperInfo() {
        File f = Wallpaper.customFile(this);
        String path = f != null ? f.getAbsolutePath().replace("/storage/emulated/0", "/sdcard") : "?";
        new Sheet(this, "Wallpaper")
                .message("Place your own image (JPG or PNG, ideally 1920 × 1080) from a computer:\n\n"
                        + "adb push image.jpg " + path + "\n\nThen press Home once.")
                .button("Done", null)
                .show();
    }

    private void askCity() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setSingleLine(true);
        input.setHint("e.g. New York");
        input.setText(prefs.city());
        input.setSelectAllOnFocus(true);
        input.setTextColor(color(R.color.text));
        input.setHintTextColor(0x99FFFFFF);
        input.setTextSize(18);
        input.setGravity(Gravity.CENTER);
        input.setBackgroundResource(R.drawable.sheet_input);
        int pad = Math.round(14 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);
        new Sheet(this, "Location for the weather")
                .message("Only this location is sent to Open-Meteo.")
                .extra(input)
                .primary("Save", () -> saveCity(input.getText().toString()))
                .button("Don't show weather", () -> { prefs.clearLocation(); refreshWeather(); })
                .button("Cancel", null)
                .show();
        input.requestFocus();
    }

    private void saveCity(String query) {
        if (query.trim().isEmpty()) return;
        showWeather("", getString(R.string.weather_loading));
        io.execute(() -> {
            try {
                Weather.Place place = Weather.geocode(query);
                main.post(() -> {
                    if (place == null) {
                        Toast.makeText(this, "Location not found", Toast.LENGTH_SHORT).show();
                    } else {
                        prefs.setLocation(place.name, place.lat, place.lon);
                    }
                    refreshWeather();
                });
            } catch (Exception e) {
                main.post(() -> {
                    Toast.makeText(this, "No connection", Toast.LENGTH_SHORT).show();
                    refreshWeather();
                });
            }
        });
    }

    private boolean weatherShown;

    private void showWeather(String temp, String text) {
        weatherShown = !temp.isEmpty();
        if (abend) {
            // Pixel font: no place/city, short and to the point
            pixelWeather.setText(temp.isEmpty() ? "" : temp + " " + text.split(" · ")[0]);
        } else {
            weatherTemp.setText(temp);
            weatherText.setText(text);
        }
    }

    // --- Weather ------------------------------------------------------------

    private void refreshWeather() {
        if (!prefs.hasLocation()) {
            showWeather("", getString(R.string.weather_off));
            return;
        }
        double lat = prefs.lat(), lon = prefs.lon();
        String city = prefs.city();
        io.execute(() -> {
            try {
                Weather.Current c = Weather.current(lat, lon);
                main.post(() -> {
                    String desc = Weather.describe(c.code);
                    lastWeatherCode = c.code;
                    applyGameWeather();
                    showWeather(Weather.formatTemp(c.temperature), desc.isEmpty() ? city : desc + " · " + city);
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (!weatherShown) showWeather("", getString(R.string.weather_error));
                });
            }
        });
    }

    // --- Daily overview ("TODAY"): day weather + appointments ------------------

    private static final long DAY_REFRESH_MS = 15 * 60 * 1000L;
    private static final int MAX_ICS_BYTES = 2 * 1024 * 1024;

    private View dayPanel;
    private Weather.Daily daily;
    private java.util.List<CalendarIcs.Event> dayEvents; // null = no calendar
    private boolean calendarError, dayLoading;
    private long dayFetchedFor, dayFetchedAt;

    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener calendarChanged = (sp, key) -> {
        if ("calendar_url".equals(key) || "overview".equals(key)) main.post(() -> updateDay(true));
    };

    private static String overviewLabel(String mode) {
        return "immer".equals(mode) ? "Always" : "aus".equals(mode) ? "Off" : "Mornings";
    }

    private void chooseOverview() {
        String current = prefs.overview();
        Sheet sheet = new Sheet(this, "Daily overview")
                .message("Weather for the day and your appointments for today."
                        + (prefs.calendarUrl().isEmpty()
                        ? "\n\nConnect a calendar: tap ⚙︎ in the phone app and paste the iCal address "
                        + "from Google Calendar." : "\n\nCalendar is connected."));
        String[][] options = {{"morgens", "Mornings (5 to 11 am)"}, {"immer", "Always"}, {"aus", "Off"}};
        for (String[] o : options) {
            Runnable pick = () -> prefs.setOverview(o[0]);
            if (o[0].equals(current)) sheet.primary("✓  " + o[1], pick); else sheet.button(o[1], pick);
        }
        if (!prefs.calendarUrl().isEmpty()) {
            sheet.button("Disconnect calendar", () -> prefs.setCalendarUrl(""));
        }
        sheet.button("Cancel", null).show();
    }

    private void updateDay(boolean force) {
        if (!abend || dayPanel == null) return;
        java.util.Calendar c = java.util.Calendar.getInstance();
        boolean show = DayPanel.visible(prefs.overview(), c.get(java.util.Calendar.HOUR_OF_DAY));
        dayPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        long now = c.getTimeInMillis();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        long dayStart = c.getTimeInMillis();
        c.add(java.util.Calendar.DAY_OF_MONTH, 1);
        long dayEnd = c.getTimeInMillis();
        if (dayStart != dayFetchedFor) { daily = null; if (dayEvents != null) dayEvents = new java.util.ArrayList<>(); }
        if (force || dayStart != dayFetchedFor || now - dayFetchedAt > DAY_REFRESH_MS) fetchDay(dayStart, dayEnd);
        DayPanel.bind(dayPanel, daily, dayEvents, calendarError, now);
    }

    private void fetchDay(long dayStart, long dayEnd) {
        if (dayLoading) return;
        dayLoading = true;
        dayFetchedFor = dayStart;
        dayFetchedAt = System.currentTimeMillis();
        boolean loc = prefs.hasLocation();
        double lat = prefs.lat(), lon = prefs.lon();
        String url = prefs.calendarUrl();
        io.execute(() -> {
            Weather.Daily d = null;
            if (loc) { try { d = Weather.daily(lat, lon); } catch (Exception ignored) {} }
            java.util.List<CalendarIcs.Event> ev = null;
            boolean err = false;
            if (!url.isEmpty()) {
                try {
                    ev = CalendarIcs.eventsBetween(Weather.fetch(url, MAX_ICS_BYTES), dayStart, dayEnd, java.util.TimeZone.getDefault());
                } catch (Exception e) {
                    err = true;
                }
            }
            final Weather.Daily fd = d; final java.util.List<CalendarIcs.Event> fev = ev; final boolean ferr = err;
            main.post(() -> {
                dayLoading = false;
                if (fd != null || !loc) daily = fd;
                if (url.isEmpty()) { dayEvents = null; calendarError = false; }
                else if (fev != null) { dayEvents = fev; calendarError = false; }
                else if (ferr && dayEvents == null) calendarError = true; // keep old appointments
                if (!url.equals(prefs.calendarUrl())) { updateDay(true); return; } // changed in the meantime
                updateDay(false);
            });
        });
    }

    @SuppressWarnings("deprecation") // Context#getColor only exists from Android 6
    private int color(int id) {
        return getResources().getColor(id);
    }
}
