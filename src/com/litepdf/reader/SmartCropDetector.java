package com.litepdf.reader;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PointF;

public class SmartCropDetector {

    public static final int FILTER_ORIGINAL = 0;
    public static final int FILTER_ENHANCE = 1;
    public static final int FILTER_WHITEN = 2;
    public static final int FILTER_BW = 3;

    /**
     * Detects 4 document corners in normalized [0..1] image coordinates:
     * [0]=top-left, [1]=top-right, [2]=bottom-right, [3]=bottom-left.
     */
    public static PointF[] detectDocumentCorners(Bitmap src) {
        if (src == null || src.getWidth() < 40 || src.getHeight() < 40) {
            return defaultCorners();
        }

        int maxDim = 220;
        float scale = (float) maxDim / Math.max(src.getWidth(), src.getHeight());
        int w = Math.max(32, Math.round(src.getWidth() * scale));
        int h = Math.max(32, Math.round(src.getHeight() * scale));

        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        int[] pixels = new int[w * h];
        small.getPixels(pixels, 0, w, 0, 0, w, h);
        small.recycle();

        int[] gray = new int[w * h];
        long sum = 0;
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            int y = (((p >> 16) & 0xFF) * 30 + ((p >> 8) & 0xFF) * 59 + (p & 0xFF) * 11) / 100;
            gray[i] = y;
            sum += y;
        }
        int mean = (int) (sum / gray.length);

        long borderSum = 0;
        int borderCount = 0;
        int pad = Math.max(2, Math.min(w, h) / 25);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (x < pad || x >= w - pad || y < pad || y >= h - pad) {
                    borderSum += gray[y * w + x];
                    borderCount++;
                }
            }
        }
        int borderMean = borderCount > 0 ? (int) (borderSum / borderCount) : mean;

        int thresh = Math.max(mean + 8, (borderMean + mean) / 2 + 12);
        thresh = Math.max(95, Math.min(220, thresh));
        boolean[] mask = new boolean[w * h];
        int brightCount = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                if (gray[y * w + x] >= thresh) {
                    mask[y * w + x] = true;
                    brightCount++;
                }
            }
        }

        float ratio = (float) brightCount / (w * h);
        PointF[] corners = null;
        if (ratio >= 0.12f && ratio <= 0.88f) {
            corners = findQuadFromMask(mask, w, h);
        }

        if (corners == null) {
            boolean[] edges = new boolean[w * h];
            int edgeCount = 0;
            for (int y = 2; y < h - 2; y++) {
                for (int x = 2; x < w - 2; x++) {
                    int gx = -gray[(y - 1) * w + (x - 1)] + gray[(y - 1) * w + (x + 1)]
                            - 2 * gray[y * w + (x - 1)] + 2 * gray[y * w + (x + 1)]
                            - gray[(y + 1) * w + (x - 1)] + gray[(y + 1) * w + (x + 1)];
                    int gy = -gray[(y - 1) * w + (x - 1)] - 2 * gray[(y - 1) * w + x] - gray[(y - 1) * w + (x + 1)]
                            + gray[(y + 1) * w + (x - 1)] + 2 * gray[(y + 1) * w + x] + gray[(y + 1) * w + (x + 1)];
                    if (Math.abs(gx) + Math.abs(gy) > 160) {
                        edges[y * w + x] = true;
                        edgeCount++;
                    }
                }
            }
            if (edgeCount > (w + h) * 2) {
                corners = findQuadFromMask(edges, w, h);
            }
        }

        if (corners == null || !isValidQuad(corners)) {
            return defaultCorners();
        }
        return corners;
    }

    private static PointF[] findQuadFromMask(boolean[] mask, int w, int h) {
        int minSum = Integer.MAX_VALUE, maxSum = Integer.MIN_VALUE;
        int minDiff = Integer.MAX_VALUE, maxDiff = Integer.MIN_VALUE;
        PointF tl = null, tr = null, br = null, bl = null;
        int kept = 0;

        for (int y = 2; y < h - 2; y++) {
            int row = y * w;
            for (int x = 2; x < w - 2; x++) {
                if (!mask[row + x]) continue;
                int n = (mask[row + x - 1] ? 1 : 0)
                        + (mask[row + x + 1] ? 1 : 0)
                        + (mask[row - w + x] ? 1 : 0)
                        + (mask[row + w + x] ? 1 : 0);
                if (n < 2) continue;

                kept++;
                int s = x + y;
                int d = x - y;
                if (s < minSum) { minSum = s; tl = new PointF((float) x / w, (float) y / h); }
                if (s > maxSum) { maxSum = s; br = new PointF((float) x / w, (float) y / h); }
                if (d > maxDiff) { maxDiff = d; tr = new PointF((float) x / w, (float) y / h); }
                if (d < minDiff) { minDiff = d; bl = new PointF((float) x / w, (float) y / h); }
            }
        }

        if (kept < 60 || tl == null || tr == null || br == null || bl == null) {
            return null;
        }
        return new PointF[]{tl, tr, br, bl};
    }

    private static boolean isValidQuad(PointF[] c) {
        float area = 0f;
        for (int i = 0; i < 4; i++) {
            PointF a = c[i];
            PointF b = c[(i + 1) % 4];
            area += (a.x * b.y - b.x * a.y);
        }
        area = Math.abs(area) * 0.5f;
        return area >= 0.15f && area <= 0.99f;
    }

    public static PointF[] defaultCorners() {
        return new PointF[]{
                new PointF(0.06f, 0.06f),
                new PointF(0.94f, 0.06f),
                new PointF(0.94f, 0.94f),
                new PointF(0.06f, 0.94f)
        };
    }

    public static Bitmap rotateBitmap90(Bitmap src) {
        if (src == null) return null;
        Matrix m = new Matrix();
        m.postRotate(90f);
        Bitmap out = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
        if (out != src) {
            src.recycle();
        }
        return out;
    }

    public static PointF[] rotateCorners90(PointF[] corners) {
        // Rotating image 90° clockwise: (x, y) -> (1 - y, x)
        // Old BL(3) becomes new TL(0), TL(0)->TR(1), TR(1)->BR(2), BR(2)->BL(3)
        PointF[] rotated = new PointF[4];
        rotated[0] = new PointF(1f - corners[3].y, corners[3].x);
        rotated[1] = new PointF(1f - corners[0].y, corners[0].x);
        rotated[2] = new PointF(1f - corners[1].y, corners[1].x);
        rotated[3] = new PointF(1f - corners[2].y, corners[2].x);
        return rotated;
    }

    /**
     * Fast ColorFilter for instant live preview in CropView.
     */
    public static ColorFilter getPreviewColorFilter(int filter) {
        if (filter == FILTER_ENHANCE) {
            float c = 1.38f;
            float b = -18f;
            return new ColorMatrixColorFilter(new float[]{
                    c, 0, 0, 0, b,
                    0, c, 0, 0, b,
                    0, 0, c, 0, b,
                    0, 0, 0, 1, 0
            });
        } else if (filter == FILTER_WHITEN) {
            float c = 1.65f;
            float b = -30f;
            ColorMatrix cm = new ColorMatrix(new float[]{
                    c, 0, 0, 0, b,
                    0, c, 0, 0, b,
                    0, 0, c, 0, b,
                    0, 0, 0, 1, 0
            });
            ColorMatrix sat = new ColorMatrix();
            sat.setSaturation(0.35f);
            cm.postConcat(sat);
            return new ColorMatrixColorFilter(cm);
        } else if (filter == FILTER_BW) {
            ColorMatrix gray = new ColorMatrix();
            gray.setSaturation(0f);
            float c = 1.85f;
            float b = -55f;
            ColorMatrix boost = new ColorMatrix(new float[]{
                    c, 0, 0, 0, b,
                    0, c, 0, 0, b,
                    0, 0, c, 0, b,
                    0, 0, 0, 1, 0
            });
            gray.postConcat(boost);
            return new ColorMatrixColorFilter(gray);
        }
        return null;
    }

    /**
     * Perspective-warps the selected quad and applies the chosen filter
     * (including true illumination-division shadow removal for FILTER_WHITEN).
     */
    public static Bitmap warpAndFilter(Bitmap src, PointF[] normCorners, int filter) {
        float sw = src.getWidth();
        float sh = src.getHeight();

        float tlx = normCorners[0].x * sw, tly = normCorners[0].y * sh;
        float trx = normCorners[1].x * sw, try_ = normCorners[1].y * sh;
        float brx = normCorners[2].x * sw, bry = normCorners[2].y * sh;
        float blx = normCorners[3].x * sw, bly = normCorners[3].y * sh;

        float topW = dist(tlx, tly, trx, try_);
        float botW = dist(blx, bly, brx, bry);
        float leftH = dist(tlx, tly, blx, bly);
        float rightH = dist(trx, try_, brx, bry);

        int dstW = Math.max(200, Math.round(Math.max(topW, botW)));
        int dstH = Math.max(200, Math.round(Math.max(leftH, rightH)));

        int maxOut = 1800;
        if (Math.max(dstW, dstH) > maxOut) {
            float f = (float) maxOut / Math.max(dstW, dstH);
            dstW = Math.max(200, Math.round(dstW * f));
            dstH = Math.max(200, Math.round(dstH * f));
        }

        Matrix matrix = new Matrix();
        matrix.setPolyToPoly(
                new float[]{tlx, tly, trx, try_, brx, bry, blx, bly}, 0,
                new float[]{0f, 0f, dstW, 0f, dstW, dstH, 0f, dstH}, 0, 4);

        Bitmap out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(Color.WHITE);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (filter == FILTER_WHITEN) {
            canvas.drawBitmap(src, matrix, paint);
            removeShadowsInPlace(out);
            return out;
        }

        ColorFilter cf = getPreviewColorFilter(filter);
        if (cf != null) {
            paint.setColorFilter(cf);
        }
        canvas.drawBitmap(src, matrix, paint);
        return out;
    }

    /**
     * Fast background illumination division to remove shadows and whiten paper.
     */
    private static void removeShadowsInPlace(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();

        // Downsample heavily to estimate smooth local illumination/shadow field
        int gw = Math.max(12, w / 28);
        int gh = Math.max(12, h / 28);
        Bitmap tiny = Bitmap.createScaledBitmap(bmp, gw, gh, true);
        // Box blur twice on tiny grid so text disappears and only shadow gradient remains
        int[] tinyPx = new int[gw * gh];
        tiny.getPixels(tinyPx, 0, gw, 0, 0, gw, gh);
        tiny.recycle();

        int[] bgLum = new int[gw * gh];
        for (int i = 0; i < tinyPx.length; i++) {
            int p = tinyPx[i];
            bgLum[i] = (((p >> 16) & 0xFF) * 30 + ((p >> 8) & 0xFF) * 59 + (p & 0xFF) * 11) / 100;
        }

        for (int pass = 0; pass < 2; pass++) {
            int[] next = new int[gw * gh];
            for (int y = 0; y < gh; y++) {
                for (int x = 0; x < gw; x++) {
                    int maxVal = 0;
                    int sum = 0;
                    int cnt = 0;
                    for (int dy = -1; dy <= 1; dy++) {
                        int ny = Math.max(0, Math.min(gh - 1, y + dy));
                        for (int dx = -1; dx <= 1; dx++) {
                            int nx = Math.max(0, Math.min(gw - 1, x + dx));
                            int v = bgLum[ny * gw + nx];
                            if (v > maxVal) maxVal = v;
                            sum += v;
                            cnt++;
                        }
                    }
                    // Bias slightly toward brighter neighbors (paper background)
                    next[y * gw + x] = Math.max(85, (sum / cnt + maxVal) / 2);
                }
            }
            bgLum = next;
        }

        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);

        for (int y = 0; y < h; y++) {
            int gy = Math.min(gh - 1, (y * gh) / h);
            int rowOff = y * w;
            int gOff = gy * gw;
            for (int x = 0; x < w; x++) {
                int gx = Math.min(gw - 1, (x * gw) / w);
                int bg = bgLum[gOff + gx];
                int p = pixels[rowOff + x];
                int r = (p >> 16) & 0xFF;
                int g = (p >> 8) & 0xFF;
                int b = p & 0xFF;

                // Divide by local illumination & push near-white to crisp pure white
                int nr = Math.min(255, (r * 250) / bg);
                int ng = Math.min(255, (g * 250) / bg);
                int nb = Math.min(255, (b * 250) / bg);

                int lum = (nr * 30 + ng * 59 + nb * 11) / 100;
                if (lum > 218) {
                    nr = 255;
                    ng = 255;
                    nb = 255;
                } else {
                    // Gently sharpen darker ink
                    nr = clamp255((int) ((nr - 128) * 1.18f + 128));
                    ng = clamp255((int) ((ng - 128) * 1.18f + 128));
                    nb = clamp255((int) ((nb - 128) * 1.18f + 128));
                }
                pixels[rowOff + x] = 0xFF000000 | (nr << 16) | (ng << 8) | nb;
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h);
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}
