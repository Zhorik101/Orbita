package ru.mirea.orbita;

import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONObject;

final class CustomColors {
    private CustomColors() {}

    static final int BLACK = 0xff000000;
    static final int WHITE = 0xffffffff;
    static int alpha(int c) { return (c >>> 24) & 0xff; }
    static int red(int c) { return (c >>> 16) & 0xff; }
    static int green(int c) { return (c >>> 8) & 0xff; }
    static int blue(int c) { return c & 0xff; }
    static int rgb(int r, int g, int b) { return argb(255, r, g, b); }
    static int argb(int a, int r, int g, int b) {
        return ((a & 0xff) << 24) | ((r & 0xff) << 16) | ((g & 0xff) << 8) | (b & 0xff);
    }
    static float luminance(int c) {
        double r = linear(red(c) / 255.0);
        double g = linear(green(c) / 255.0);
        double b = linear(blue(c) / 255.0);
        return (float) (0.2126 * r + 0.7152 * g + 0.0722 * b);
    }
    private static double linear(double s) {
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    static final String PREF_THEME_TOKENS = "orbitaTheme";

    static final class ThemePalette {
        final int bg;
        final int panel;
        final int surface;
        final int chrome;
        final int edge;
        final int text;
        final int muted;
        final int accent;
        final int onAccent;
        final int scannerAccent;
        final int danger;
        final int success;
        final int warning;
        final boolean dark;
        final String glassMode;

        ThemePalette(
            int bg, int panel, int surface, int chrome, int edge,
            int text, int muted, int accent, int onAccent, int scannerAccent,
            int danger, int success, int warning, boolean dark, String glassMode
        ) {
            this.bg = bg;
            this.panel = panel;
            this.surface = surface;
            this.chrome = chrome;
            this.edge = edge;
            this.text = text;
            this.muted = muted;
            this.accent = accent;
            this.onAccent = onAccent;
            this.scannerAccent = scannerAccent;
            this.danger = danger;
            this.success = success;
            this.warning = warning;
            this.dark = dark;
            this.glassMode = glassMode;
        }

        boolean glassEnabled() {
            return !"off".equals(glassMode);
        }

        int withAlpha(int color, int alpha) {
            return argb(Math.max(0, Math.min(255, alpha)), red(color), green(color), blue(color));
        }

        static ThemePalette resolve(Intent intent, SharedPreferences prefs) {
            String raw = intent != null ? intent.getStringExtra("theme") : null;
            if ((raw == null || raw.isEmpty()) && prefs != null) {
                raw = prefs.getString(PREF_THEME_TOKENS, null);
            }
            if (raw != null && !raw.isEmpty()) {
                ThemePalette parsed = fromJson(raw);
                if (parsed != null) return parsed;
            }
            int fallbackBg = intent != null ? intent.getIntExtra("background", 0) : 0;
            if (fallbackBg == 0 && prefs != null) {
                try {
                    JSONObject snap = new JSONObject(WidgetTasks.read(prefs));
                    if ("custom".equals(snap.optString("appearanceMode")) && snap.has("customAppearance")) {
                        JSONObject custom = snap.optJSONObject("customAppearance");
                        if (custom != null) {
                            int bgColor = background(parseHex(custom.optString("background"), 0xff090b10));
                            int panelColor = panel(bgColor);
                            int ac = accent(parseHex(custom.optString("accent"), 0xffa9c4ff), bgColor, panelColor);
                            return derive(bgColor, ac, panelColor, snap.optString("glassEffect", "normal"));
                        }
                    }
                    String theme = snap.optString("theme", "dark");
                    int bgColor = "dark".equals(theme) ? 0xff090b10 : 0xfff4f5f9;
                    int ac = switch (theme) {
                        case "green" -> 0xff718967;
                        case "pink" -> 0xffbb7f9d;
                        case "blue" -> 0xff638cbd;
                        case "violet" -> 0xff7060dc;
                        default -> 0xffa9c4ff;
                    };
                    return derive(bgColor, ac, panel(bgColor), snap.optString("glassEffect", "normal"));
                } catch (Exception ignored) {}
            }
            if (fallbackBg == 0) fallbackBg = 0xff090b10;
            boolean dark = luminance(fallbackBg) < .24f;
            int ac = dark ? 0xffa9c4ff : 0xff6050d8;
            return derive(fallbackBg, ac, panel(fallbackBg), "normal");
        }

        static ThemePalette fromJson(String raw) {
            try {
                JSONObject o = new JSONObject(raw);
                int bg = parseHex(o.optString("bg"), 0xff090b10);
                boolean dark = o.has("dark") ? o.optBoolean("dark") : luminance(bg) < .24f;
                int panel = parseHex(o.optString("panel"), panel(bg));
                int accentColor = parseHex(o.optString("accent"), dark ? 0xffa9c4ff : 0xff6050d8);
                ThemePalette fallback = derive(bg, accentColor, panel, o.optString("glassMode", "normal"));
                int surface = parseColorOrDefault(o.optString("surface"), fallback.surface);
                int chrome = parseColorOrDefault(o.optString("chrome"), fallback.chrome);
                int edge = parseColorOrDefault(o.optString("edge"), fallback.edge);
                int text = parseHex(o.optString("text"), fallback.text);
                int muted = parseHex(o.optString("muted"), fallback.muted);
                int onAccent = parseHex(o.optString("onAccent"), fallback.onAccent);
                int scannerAccent = parseHex(o.optString("scannerAccent"), fallback.scannerAccent);
                return new ThemePalette(
                    bg, panel, surface, chrome, edge,
                    text, muted, accentColor, onAccent, scannerAccent,
                    fallback.danger, fallback.success, fallback.warning, dark,
                    o.optString("glassMode", "normal")
                );
            } catch (Exception ignored) {
                return null;
            }
        }

        static ThemePalette derive(int bg, int accentColor, int panelColor, String glassMode) {
            boolean dark = luminance(bg) < .24f;
            int text = dark ? WHITE : 0xff111318;
            int ac = accent(accentColor, bg, panelColor);
            int onAccent = luminance(ac) < .32f ? WHITE : 0xff101218;
            int edge = mix(panelColor, text, dark ? .20 : .16);
            edge = mix(edge, ac, dark ? .24 : .18);
            int muted = mix(panelColor, text, dark ? .64 : .62);
            String mode = glassMode == null ? "normal" : glassMode;
            int alpha = switch (mode) {
                case "off" -> 255;
                case "low" -> dark ? 198 : 208;
                case "strong" -> dark ? 158 : 174;
                default -> dark ? 174 : 188;
            };
            int surfaceTint = mix(panelColor, ac, dark ? .06 : .045);
            int surface = argb(alpha, red(surfaceTint), green(surfaceTint), blue(surfaceTint));
            int chromeAlpha = "off".equals(mode) ? 255 : Math.min(242, alpha + 22);
            int chrome = argb(chromeAlpha, red(surfaceTint), green(surfaceTint), blue(surfaceTint));
            int scannerAccent = mix(accentColor, dark ? 0xffffffff : ac, dark ? .12 : 0.0);
            if (contrast(scannerAccent, bg) < 3.6) scannerAccent = ac;
            int danger = dark ? 0xffff8397 : 0xffc63651;
            int success = dark ? 0xff5ce0a0 : 0xff1e8a55;
            int warning = dark ? 0xfff5c05b : 0xffb36c07;
            return new ThemePalette(
                bg, panelColor, surface, chrome, edge,
                text, muted, ac, onAccent, scannerAccent,
                danger, success, warning, dark, mode
            );
        }
    }

    static int parseHex(String value, int fallback) {
        if (value == null) return fallback;
        String clean = value.trim();
        if (clean.matches("#[a-fA-F0-9]{6}")) {
            try { return (int) (0xff000000L | Long.parseLong(clean.substring(1), 16)); } catch (Exception ignored) {}
        }
        return fallback;
    }

    static int parseColorOrDefault(String value, int fallback) {
        if (value == null || value.isEmpty()) return fallback;
        String clean = value.trim();
        if (clean.startsWith("#")) {
            try {
                if (clean.length() == 7) return (int) (0xff000000L | Long.parseLong(clean.substring(1), 16));
                if (clean.length() == 9) return (int) Long.parseLong(clean.substring(1), 16);
            } catch (Exception ignored) {}
        }
        if (clean.startsWith("rgba(") && clean.endsWith(")")) {
            try {
                String[] parts = clean.substring(5, clean.length() - 1).split(",");
                if (parts.length == 4) {
                    int r = Math.round(Float.parseFloat(parts[0].trim()));
                    int g = Math.round(Float.parseFloat(parts[1].trim()));
                    int b = Math.round(Float.parseFloat(parts[2].trim()));
                    int a = Math.round(Float.parseFloat(parts[3].trim()) * 255f);
                    return argb(Math.max(0, Math.min(255, a)),
                        Math.max(0, Math.min(255, r)),
                        Math.max(0, Math.min(255, g)),
                        Math.max(0, Math.min(255, b)));
                }
            } catch (Exception ignored) {}
        }
        return fallback;
    }

    static int mix(int from, int to, double amount) {
        double clamped = Math.max(0.0, Math.min(1.0, amount));
        return rgb(
            (int) Math.round(red(from) * (1 - clamped) + red(to) * clamped),
            (int) Math.round(green(from) * (1 - clamped) + green(to) * clamped),
            (int) Math.round(blue(from) * (1 - clamped) + blue(to) * clamped)
        );
    }

    static int background(int color) {
        int max = Math.max(red(color), Math.max(green(color), blue(color)));
        int min = Math.min(red(color), Math.min(green(color), blue(color)));
        int spread = max - min;
        float lum = luminance(color);
        boolean dark = lum < .24f;
        // Keep user's saturation alive instead of flattening rich themes to gray; gently soften only extreme neon.
        double neonSoften = spread > 175 ? (spread - 175) / 420.0 : 0.0;
        double midSoften = (lum > .16f && lum < .36f && spread > 120) ? .14 : 0.0;
        double amount = Math.min(.22, Math.max(neonSoften, midSoften));
        return mix(color, dark ? 0xff0d1017 : 0xfff4f6fb, amount);
    }

    static int panel(int background) {
        boolean dark = luminance(background) < .24f;
        return mix(background, WHITE, dark ? .11 : .66);
    }

    static int accent(int color, int background, int panel) {
        int text = luminance(background) < .24f ? WHITE : 0xff111318;
        for (int i = 0; i < 20 && (contrast(color, background) < 4.5 || contrast(color, panel) < 4.5); i++) {
            color = mix(color, text, .20);
        }
        return color;
    }

    static double contrast(int first, int second) {
        float a = luminance(first), b = luminance(second);
        return (Math.max(a, b) + .05) / (Math.min(a, b) + .05);
    }
}
