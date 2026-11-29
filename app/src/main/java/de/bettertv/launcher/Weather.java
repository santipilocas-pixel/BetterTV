package de.bettertv.launcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Weather via Open-Meteo (open-meteo.com): free, no API key, no account.
 * Only the location (coordinates) is transmitted.
 */
final class Weather {
    private Weather() {}

    static final class Place {
        final String name;
        final double lat;
        final double lon;
        Place(String name, double lat, double lon) { this.name = name; this.lat = lat; this.lon = lon; }
    }

    static final class Current {
        final double temperature;
        final int code;
        Current(double temperature, int code) { this.temperature = temperature; this.code = code; }
    }

    /** Forecast for today: high/low, weather code, chance of rain (%). */
    static final class Daily {
        final double max, min; final int code, rain;
        Daily(double max, double min, int code, int rain) { this.max = max; this.min = min; this.code = code; this.rain = rain; }
    }

    static Daily daily(double lat, double lon) throws IOException {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max"
                        + "&forecast_days=1&timezone=auto", lat, lon);
        try {
            JSONObject d = new JSONObject(get(url)).getJSONObject("daily");
            JSONArray rain = d.optJSONArray("precipitation_probability_max");
            return new Daily(d.getJSONArray("temperature_2m_max").getDouble(0),
                    d.getJSONArray("temperature_2m_min").getDouble(0),
                    d.getJSONArray("weather_code").getInt(0),
                    rain == null || rain.isNull(0) ? -1 : rain.getInt(0));
        } catch (org.json.JSONException e) {
            throw new IOException("Invalid response", e);
        }
    }

    /** Search for a place by name. Returns null if nothing was found. */
    static Place geocode(String query) throws IOException {
        String url = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name="
                + URLEncoder.encode(query.trim(), "UTF-8");
        try {
            JSONObject json = new JSONObject(get(url));
            JSONArray results = json.optJSONArray("results");
            if (results == null || results.length() == 0) return null;
            JSONObject r = results.getJSONObject(0);
            return new Place(r.getString("name"), r.getDouble("latitude"), r.getDouble("longitude"));
        } catch (org.json.JSONException e) {
            throw new IOException("Invalid response", e);
        }
    }

    static Current current(double lat, double lon) throws IOException {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,weather_code&timezone=auto", lat, lon);
        try {
            JSONObject cur = new JSONObject(get(url)).getJSONObject("current");
            return new Current(cur.getDouble("temperature_2m"), cur.getInt("weather_code"));
        } catch (org.json.JSONException e) {
            throw new IOException("Invalid response", e);
        }
    }

    static String formatTemp(double celsius) {
        long rounded = Math.round(celsius);
        return rounded + "°";
    }

    /** WMO weather code -> short English description. */
    static String describe(int code) {
        switch (code) {
            case 0: return "Clear";
            case 1: return "Mostly clear";
            case 2: return "Partly cloudy";
            case 3: return "Overcast";
            case 45: case 48: return "Fog";
            case 51: case 53: case 55: return "Drizzle";
            case 56: case 57: return "Freezing drizzle";
            case 61: case 63: return "Rain";
            case 65: return "Heavy rain";
            case 66: case 67: return "Freezing rain";
            case 71: case 73: case 75: case 77: return "Snow";
            case 80: case 81: case 82: return "Rain showers";
            case 85: case 86: return "Snow showers";
            case 95: return "Thunderstorm";
            case 96: case 99: return "Thunderstorm with hail";
            default: return "";
        }
    }

    /** Load the text of an address, at most maxBytes (e.g. an iCal calendar). */
    static String fetch(String url, int maxBytes) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setInstanceFollowRedirects(true);
        try {
            int status = conn.getResponseCode();
            if (status != 200) throw new IOException("HTTP " + status);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > maxBytes) throw new IOException("Too large");
                }
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String get(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        try {
            int status = conn.getResponseCode();
            if (status != 200) throw new IOException("HTTP " + status);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            conn.disconnect();
        }
    }
}
