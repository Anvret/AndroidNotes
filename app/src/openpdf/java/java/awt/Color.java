package java.awt;

/**
 * Android has no java.awt, and OpenPDF cannot write a page without this class. Only what the
 * export needs, written for this prototype: nothing comes from the JDK. On a computer, the real one
 * is used instead.
 */
public class Color {
    public static final Color WHITE = new Color(255, 255, 255);
    public static final Color BLACK = new Color(0, 0, 0);
    public static final Color RED = new Color(255, 0, 0);
    public static final Color GREEN = new Color(0, 255, 0);
    public static final Color BLUE = new Color(0, 0, 255);

    private final int argb;

    public Color(int red, int green, int blue) {
        this(red, green, blue, 255);
    }

    public Color(int red, int green, int blue, int alpha) {
        argb = alpha << 24 | red << 16 | green << 8 | blue;
    }

    public Color(float red, float green, float blue) {
        this(red, green, blue, 1f);
    }

    public Color(float red, float green, float blue, float alpha) {
        this(toByte(red), toByte(green), toByte(blue), toByte(alpha));
    }

    private static int toByte(float share) {
        return (int) (share * 255 + 0.5f);
    }

    public int getRGB() {
        return argb;
    }

    public int getRed() {
        return argb >> 16 & 255;
    }

    public int getGreen() {
        return argb >> 8 & 255;
    }

    public int getBlue() {
        return argb & 255;
    }

    public int getAlpha() {
        return argb >>> 24;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Color && ((Color) other).argb == argb;
    }

    @Override
    public int hashCode() {
        return argb;
    }
}
