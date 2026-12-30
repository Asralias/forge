package forge.web.lab;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;

/** Ours, not Forge's. Draws a link as a QR code, which a tablet's camera opens. One size only (version 5, level L), which holds any link this app makes. */
public final class QrCode {
    private static final int SIZE = 37;
    private static final int DATA = 108;
    private static final int CHECK = 26;
    /** The most bytes this size holds, after its 12-bit heading and 4-bit end. */
    static final int MOST = DATA - 2;
    /** Level L with mask 0, as the standard encodes it. */
    private static final int FORMAT = 0x77C4;
    /** The empty edge a camera needs, in squares. */
    private static final int QUIET = 4;
    private final boolean[][] dark = new boolean[SIZE][SIZE];
    private final boolean[][] fixed = new boolean[SIZE][SIZE];

    private QrCode(final byte[] text) {
        for (int i = 0; i < SIZE; i++) {
            fix(6, i, i % 2 == 0);
            fix(i, 6, i % 2 == 0);
        }
        square(3, 3, 4);
        square(SIZE - 4, 3, 4);
        square(3, SIZE - 4, 4);
        square(30, 30, 2);
        format();
        fill(withCheck(text));
    }

    /** The link's code, scale pixels to a square, or null when the link is too long. */
    public static BufferedImage image(final String link, final int scale) {
        final byte[] text = link.getBytes(StandardCharsets.UTF_8);
        if (text.length > MOST) {
            return null;
        }
        final QrCode code = new QrCode(text);
        final int side = (SIZE + 2 * QUIET) * scale;
        final BufferedImage out = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        final Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, side, side);
        g.setColor(Color.BLACK);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (code.dark[y][x]) {
                    g.fillRect((x + QUIET) * scale, (y + QUIET) * scale, scale, scale);
                }
            }
        }
        g.dispose();
        return out;
    }

    private void fix(final int x, final int y, final boolean on) {
        dark[y][x] = on;
        fixed[y][x] = true;
    }

    /** A corner mark with its white border (reach 4), or the small mark near the fourth corner (reach 2). */
    private void square(final int cx, final int cy, final int reach) {
        for (int dy = -reach; dy <= reach; dy++) {
            for (int dx = -reach; dx <= reach; dx++) {
                final int x = cx + dx;
                final int y = cy + dy;
                final int ring = Math.max(Math.abs(dx), Math.abs(dy));
                if (x >= 0 && x < SIZE && y >= 0 && y < SIZE) {
                    fix(x, y, reach == 4 ? ring != 2 && ring != 4 : ring != 1);
                }
            }
        }
    }

    private void format() {
        for (int i = 0; i < 15; i++) {
            final boolean on = (FORMAT >> i & 1) == 1;
            if (i < 8) {
                fix(8, i < 6 ? i : i + 1, on);
                fix(SIZE - 1 - i, 8, on);
            } else {
                fix(i == 8 ? 7 : 14 - i, 8, on);
                fix(8, SIZE - 15 + i, on);
            }
        }
        fix(8, SIZE - 8, true);
    }

    /** The text with its heading and padding, then the check bytes that let a camera correct a misread. */
    private static byte[] withCheck(final byte[] text) {
        final byte[] all = new byte[DATA + CHECK];
        // The heading is 4 (bytes) and the length, so every byte after it sits across two
        all[0] = (byte) (0x40 | text.length >> 4);
        all[1] = (byte) (text.length << 4);
        for (int i = 0; i < text.length; i++) {
            all[i + 1] |= (byte) ((text[i] & 0xff) >> 4);
            all[i + 2] = (byte) (text[i] << 4);
        }
        for (int i = text.length + 2, pad = 0; i < DATA; i++, pad++) {
            all[i] = (byte) (pad % 2 == 0 ? 0xEC : 0x11);
        }
        final int[] divisor = new int[CHECK];
        divisor[CHECK - 1] = 1;
        for (int i = 0, root = 1; i < CHECK; i++, root = times(root, 2)) {
            for (int j = 0; j < CHECK; j++) {
                divisor[j] = times(divisor[j], root) ^ (j + 1 < CHECK ? divisor[j + 1] : 0);
            }
        }
        final int[] rest = new int[CHECK];
        for (int i = 0; i < DATA; i++) {
            final int lead = all[i] & 0xff ^ rest[0];
            for (int j = 0; j < CHECK; j++) {
                rest[j] = (j + 1 < CHECK ? rest[j + 1] : 0) ^ times(divisor[j], lead);
            }
        }
        for (int i = 0; i < CHECK; i++) {
            all[DATA + i] = (byte) rest[i];
        }
        return all;
    }

    /** Multiplies in the field the standard uses, where numbers stay within a byte. */
    private static int times(final int a, final int b) {
        int out = 0;
        for (int i = 7; i >= 0; i--) {
            out = out << 1 ^ (out >> 7) * 0x11D;
            out ^= (b >> i & 1) * a;
        }
        return out;
    }

    /** Lays the bits in two-wide columns from the right, up then down, and flips every other square (mask 0). */
    private void fill(final byte[] all) {
        int bit = 0;
        for (int right = SIZE - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            for (int step = 0; step < SIZE; step++) {
                for (int x = right; x > right - 2; x--) {
                    final int y = (right + 1 & 2) == 0 ? SIZE - 1 - step : step;
                    if (!fixed[y][x]) {
                        final boolean on = bit < all.length * 8 && (all[bit / 8] >> 7 - bit % 8 & 1) == 1;
                        dark[y][x] = on ^ (x + y) % 2 == 0;
                        bit++;
                    }
                }
            }
        }
    }
}
