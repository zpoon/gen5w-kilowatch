package com.nemesis.kilowatch.core;

/**
 * A small QR code maker for the remote page's address (byte mode, error correction M,
 * versions 1 to 6: up to 106 bytes). Follows ISO/IEC 18004; checked off-car by decoding
 * its output with OpenCV for every mask.
 */
public final class Qr {
    private Qr() {}

    // error correction M: { ec codewords per block, blocks, data codewords per block }
    private static final int[][] M = { {}, { 10, 1, 16 }, { 16, 1, 28 }, { 26, 1, 44 }, { 18, 2, 32 }, { 24, 2, 43 }, { 16, 4, 27 } };
    private static final int[] ALIGN = { 0, 0, 18, 22, 26, 30, 34 };

    /** the modules, [y][x], true = dark; mask -1 picks the best, as the standard says */
    public static boolean[][] encode(byte[] data, int mask) {
        int ver = 1;
        while (ver <= 6 && M[ver][1] * M[ver][2] < data.length + 2 + (ver >= 10 ? 1 : 0)) ver++;
        if (ver > 6) throw new IllegalArgumentException("too long for a version 6 QR code");
        int dataCw = M[ver][1] * M[ver][2];

        // bit stream: mode 0100, 8-bit count, bytes, terminator, pad
        int[] bits = new int[dataCw * 8];
        int n = 0;
        n = put(bits, n, 4, 4);
        n = put(bits, n, data.length, 8);
        for (byte b : data) n = put(bits, n, b & 0xff, 8);
        n = put(bits, n, 0, Math.min(4, bits.length - n));
        while (n % 8 != 0) bits[n++] = 0;
        byte[] cw = new byte[dataCw];
        for (int i = 0; i < n / 8; i++) cw[i] = (byte) byteAt(bits, i);
        for (int i = n / 8, k = 0; i < dataCw; i++, k++) cw[i] = (byte) (k % 2 == 0 ? 0xEC : 0x11);

        // blocks, error correction, interleave
        int ec = M[ver][0], blocks = M[ver][1], per = M[ver][2];
        byte[][] d = new byte[blocks][], e = new byte[blocks][];
        for (int b = 0; b < blocks; b++) {
            d[b] = new byte[per];
            System.arraycopy(cw, b * per, d[b], 0, per);
            e[b] = rs(d[b], ec);
        }
        byte[] all = new byte[blocks * (per + ec)];
        int k = 0;
        for (int i = 0; i < per; i++) for (int b = 0; b < blocks; b++) all[k++] = d[b][i];
        for (int i = 0; i < ec; i++) for (int b = 0; b < blocks; b++) all[k++] = e[b][i];

        int size = ver * 4 + 17;
        boolean best[][] = null;
        int bestScore = Integer.MAX_VALUE;
        for (int m = 0; m < 8; m++) {
            if (mask >= 0 && m != mask) continue;
            boolean[][] q = new boolean[size][size];
            boolean[][] fn = new boolean[size][size];
            functions(q, fn, ver);
            place(q, fn, all);
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) if (!fn[y][x] && masked(m, x, y)) q[y][x] = !q[y][x];
            format(q, m);
            int s = mask >= 0 ? 0 : penalty(q);
            if (s < bestScore) { bestScore = s; best = q; }
        }
        return best;
    }

    private static int put(int[] bits, int n, int v, int len) {
        for (int i = len - 1; i >= 0; i--) bits[n++] = (v >> i) & 1;
        return n;
    }

    private static int byteAt(int[] bits, int i) {
        int v = 0;
        for (int j = 0; j < 8; j++) v = v << 1 | bits[i * 8 + j];
        return v;
    }

    // ---------------------------------------------------------------- Reed-Solomon over GF(256), 0x11d

    private static final int[] EXP = new int[512], LOG = new int[256];
    static {
        int x = 1;
        for (int i = 0; i < 255; i++) { EXP[i] = x; LOG[x] = i; x <<= 1; if (x >= 256) x ^= 0x11d; }
        for (int i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
    }

    private static int mul(int a, int b) { return a == 0 || b == 0 ? 0 : EXP[LOG[a] + LOG[b]]; }

    static byte[] rs(byte[] data, int ec) {
        int[] g = { 1 };
        for (int i = 0; i < ec; i++) {
            int[] ng = new int[g.length + 1];
            for (int j = 0; j < g.length; j++) { ng[j] ^= g[j]; ng[j + 1] ^= mul(g[j], EXP[i]); }
            g = ng;
        }
        int[] r = new int[ec];
        for (byte b : data) {
            int f = (b & 0xff) ^ r[0];
            System.arraycopy(r, 1, r, 0, ec - 1);
            r[ec - 1] = 0;
            for (int j = 0; j < ec; j++) r[j] ^= mul(g[j + 1], f);
        }
        byte[] out = new byte[ec];
        for (int i = 0; i < ec; i++) out[i] = (byte) r[i];
        return out;
    }

    // ---------------------------------------------------------------- layout

    private static void functions(boolean[][] q, boolean[][] fn, int ver) {
        int size = q.length;
        finder(q, fn, 0, 0); finder(q, fn, size - 7, 0); finder(q, fn, 0, size - 7);
        for (int i = 0; i < size; i++) {
            if (!fn[6][i]) { q[6][i] = i % 2 == 0; fn[6][i] = true; }
            if (!fn[i][6]) { q[i][6] = i % 2 == 0; fn[i][6] = true; }
        }
        if (ver >= 2) {
            int a = ALIGN[ver];
            for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) {
                q[a + y][a + x] = Math.max(Math.abs(x), Math.abs(y)) != 1;
                fn[a + y][a + x] = true;
            }
        }
        // format areas (filled later) and the dark module
        for (int i = 0; i < 9; i++) { fn[8][i] = true; fn[i][8] = true; }
        for (int i = 0; i < 8; i++) { fn[8][size - 1 - i] = true; fn[size - 1 - i][8] = true; }
        q[size - 8][8] = true;
    }

    private static void finder(boolean[][] q, boolean[][] fn, int x0, int y0) {
        int size = q.length;
        for (int y = -1; y <= 7; y++) for (int x = -1; x <= 7; x++) {
            int xx = x0 + x, yy = y0 + y;
            if (xx < 0 || yy < 0 || xx >= size || yy >= size) continue;
            int d = Math.max(Math.abs(x - 3), Math.abs(y - 3));
            q[yy][xx] = d != 2 && d != 4;
            fn[yy][xx] = true;
        }
    }

    private static void place(boolean[][] q, boolean[][] fn, byte[] all) {
        int size = q.length, bit = 0, total = all.length * 8;
        boolean up = true;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int i = 0; i < size; i++) {
                int y = up ? size - 1 - i : i;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (fn[y][x]) continue;
                    boolean dark = bit < total && ((all[bit / 8] >> (7 - bit % 8)) & 1) == 1;
                    q[y][x] = dark;
                    bit++;
                }
            }
            up = !up;
        }
    }

    private static boolean masked(int m, int x, int y) {
        switch (m) {
            case 0: return (x + y) % 2 == 0;
            case 1: return y % 2 == 0;
            case 2: return x % 3 == 0;
            case 3: return (x + y) % 3 == 0;
            case 4: return (x / 3 + y / 2) % 2 == 0;
            case 5: return x * y % 2 + x * y % 3 == 0;
            case 6: return (x * y % 2 + x * y % 3) % 2 == 0;
            default: return ((x + y) % 2 + x * y % 3) % 2 == 0;
        }
    }

    private static void format(boolean[][] q, int mask) {
        int size = q.length;
        int data = (0 << 3) | mask;            // level M is 00
        int rem = data;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >> 9) * 0x537);
        int bits = ((data << 10) | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++) q[i][8] = bit(bits, i);
        q[7][8] = bit(bits, 6);
        q[8][8] = bit(bits, 7);
        q[8][7] = bit(bits, 8);
        for (int i = 9; i < 15; i++) q[8][14 - i] = bit(bits, i);
        for (int i = 0; i < 8; i++) q[8][size - 1 - i] = bit(bits, i);
        for (int i = 8; i < 15; i++) q[size - 15 + i][8] = bit(bits, i);
        q[size - 8][8] = true;
    }

    private static boolean bit(int v, int i) { return ((v >> i) & 1) != 0; }

    private static int penalty(boolean[][] q) {
        int size = q.length, s = 0, dark = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (int a = 0; a < size; a++) {
                int run = 1;
                for (int b = 1; b < size; b++) {
                    boolean c = pass == 0 ? q[a][b] : q[b][a], p = pass == 0 ? q[a][b - 1] : q[b - 1][a];
                    if (c == p) { run++; if (run == 5) s += 3; else if (run > 5) s++; } else run = 1;
                }
                for (int b = 0; b + 10 < size; b++) {
                    boolean m1 = true, m2 = true;
                    for (int k = 0; k < 11; k++) {
                        boolean c = pass == 0 ? q[a][b + k] : q[b + k][a];
                        boolean want = k == 0 || k == 2 || k == 3 || k == 4 || k == 6;
                        if (c != want) m1 = false;
                        boolean want2 = k == 4 || k == 6 || k == 7 || k == 8 || k == 10;
                        if (c != want2) m2 = false;
                    }
                    if (m1) s += 40;
                    if (m2) s += 40;
                }
            }
        }
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            if (q[y][x]) dark++;
            if (y + 1 < size && x + 1 < size && q[y][x] == q[y][x + 1] && q[y][x] == q[y + 1][x] && q[y][x] == q[y + 1][x + 1]) s += 3;
        }
        int pct = dark * 100 / (size * size);
        s += Math.abs(pct - 50) / 5 * 10;
        return s;
    }
}
