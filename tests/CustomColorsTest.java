package ru.mirea.orbita;

public class CustomColorsTest {
    public static void main(String[] args) {
        int richEmerald = CustomColors.background(0xff0a4f38);
        check(CustomColors.green(richEmerald) - CustomColors.red(richEmerald) > 45);
        int panel = CustomColors.panel(richEmerald);
        int accent = CustomColors.accent(0xff42f59b, richEmerald, panel);
        check(CustomColors.contrast(accent, richEmerald) >= 4.5);
        check(CustomColors.contrast(accent, panel) >= 4.5);

        var normal = CustomColors.ThemePalette.derive(0xff090b10, 0xffa9c4ff, 0xff1a1d26, "normal");
        check(normal.dark);
        check(normal.glassEnabled());
        check(normal.accent == 0xffa9c4ff);
        check(CustomColors.alpha(normal.surface) > 0 && CustomColors.alpha(normal.surface) < 255);
        check(CustomColors.alpha(normal.chrome) > CustomColors.alpha(normal.surface));

        var strong = CustomColors.ThemePalette.derive(0xff090b10, 0xff42f59b, 0xff1a1d26, "strong");
        check(strong.glassEnabled());
        check(CustomColors.alpha(strong.surface) < CustomColors.alpha(normal.surface));

        var off = CustomColors.ThemePalette.derive(0xfff4f5f9, 0xff7060dc, 0xffffffff, "off");
        check(!off.glassEnabled());
        check(!off.dark);
        check(CustomColors.alpha(off.surface) == 255);

        System.out.println("PASS CustomColors saturation preservation, ThemePalette derive and glass modes");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
