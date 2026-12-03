package com.ebrah.sentra;

/** Two luxury palettes: pearl/champagne for daylight (max contrast in sun) and graphite/gold for night. */
public final class Theme {
    public final boolean day;
    public final int bgTop, bgBottom, sheen, glow;
    public final int card, cardBottom, cardStroke, cardShadow;
    public final int text, muted, accent, accentLight, accentDeep;
    public final int glyph, halo, track, tickOn, tickOff, tickLabel;
    public final int playFg, drawerBg, ok, warn, artTop, artBottom;

    private Theme(boolean day) {
        this.day = day;
        if (day) {
            bgTop = 0xFFF4F0E9; bgBottom = 0xFFDDD5C8; sheen = 0x80FFFFFF; glow = 0x33C9A55F;
            card = 0xFFFFFFFF; cardBottom = 0xFFF8F5F0; cardStroke = 0xFFDCD2C2; cardShadow = 0x40000000;
            text = 0xFF14110D; muted = 0xFF5A5247;
            accent = 0xFF946F2E; accentLight = 0xFFD2B06C; accentDeep = 0xFF6E5020;
            glyph = 0xFF14110D; halo = 0x2EB08A45;
            track = 0xFFEAE3D7; tickOn = 0xFF14110D; tickOff = 0xFFB8AD9B; tickLabel = 0xFF5A5247;
            playFg = 0xFFFFFFFF; drawerBg = 0xF7F4F0E9; ok = 0xFF15803D; warn = 0xFFB45309;
            artTop = 0xFFF1E7D4; artBottom = 0xFFD9C49A;
        } else {
            bgTop = 0xFF1C1C20; bgBottom = 0xFF0E0E11; sheen = 0x10FFFFFF; glow = 0x26D4AF6A;
            card = 0xFF26262B; cardBottom = 0xFF1C1C20; cardStroke = 0xFF3D372C; cardShadow = 0x80000000;
            text = 0xFFF6F2EA; muted = 0xFFAAA295;
            accent = 0xFFD4AF6A; accentLight = 0xFFF0DAA8; accentDeep = 0xFFA6823F;
            glyph = 0xFFEAD2A0; halo = 0x22D4AF6A;
            track = 0xFF34343A; tickOn = 0xFFF6F2EA; tickOff = 0xFF4F4B44; tickLabel = 0xFF948C7F;
            playFg = 0xFF15130F; drawerBg = 0xF5141417; ok = 0xFF4ADE80; warn = 0xFFFBBF24;
            artTop = 0xFF3A342A; artBottom = 0xFF1E1C19;
        }
    }

    public static final Theme DAY = new Theme(true), NIGHT = new Theme(false);
    public static Theme T = DAY;
}
