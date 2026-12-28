package com.litepdf.reader;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PointF;

public class SmartCropDetector {

    public static final int FILTER_ORIGINAL = 0;
    public static final int FILTER_ENHANCE = 1;
    public static final int FILTER_BW = 2;

    /**
     * Detects 4 document corners in normalized [0..1] image coordinates:
     * [0]=top-left, [1]=top-right, [2]=bottom-right, [3]=bottom-left.
     * Falls back cleanly to a 6% inset rectangle if contrast is too low.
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

        // Grayscale luminance
        int[] gray = new int[w * h];
        long sum = 0;
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            int r = (p >> 16) & 0xFF;
            int g = (p >> 8) & 0xFF;
            int b = p & 0xFF;
            int y = (r * 30 + g * 59 + b * 11) / 100;
            gray[i] = y;
            sum += y;
        }
        int mean = (int) (sum / gray.length);

        // Estimate background brightness from outer border ring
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

        // Build binary paper mask (document usually brighter than surrounding table/surface)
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

        // If brightness mask covers a reasonable paper area (12%..88%), try it first
        float ratio = (float) brightCount / (w * h);
        PointF[] corners = null;
        if (ratio >= 0.12f && ratio <= 0.88f) {
            corners = findQuadFromMask(mask, w, h);
        }

        // Fallback: Sobel edge-based extreme corners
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
                    int mag = Math.abs(gx) + Math.abs(gy);
                    if (mag > 160) {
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
        // Light denoise: keep pixel only if at least 2 of 4 cardinal neighbors are active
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
        // Shoelace area check: must cover at least 15% of the image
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

    /**
     * Perspective-warps the selected quad from src into a flat rectangular Bitmap
     * and applies the selected document filter.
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

        // Cap max output side for memory efficiency while keeping crisp document text
        int maxOut = 1800;
        if (Math.max(dstW, dstH) > maxOut) {
            float f = (float) maxOut / Math.max(dstW, dstH);
            dstW = Math.max(200, Math.round(dstW * f));
            dstH = Math.max(200, Math.round(dstH * f));
        }

        float[] srcPts = new float[]{
                tlx, tly,
                trx, try_,
                brx, bry,
                blx, bly
        };
        float[] dstPts = new float[]{
                0f, 0f,
                dstW, 0f,
                dstW, dstH,
                0f, dstH
        };

        Matrix matrix = new Matrix();
        matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4);

        Bitmap out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(Color.WHITE);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (filter == FILTER_ENHANCE) {
            // Crisp document contrast & brightness boost (CamScanner Magic Color feel)
            float contrast = 1.38f;
            float brightness = -18f;
            ColorMatrix cm = new ColorMatrix(new float[]{
                    contrast, 0, 0, 0, brightness,
                    0, contrast, 0, 0, brightness,
                    0, 0, contrast, 0, brightness,
                    0, 0, 0, 1, 0
            });
            paint.setColorFilter(new ColorMatrixColorFilter(cm));
        } else if (filter == FILTER_BW) {
            ColorMatrix gray = new ColorMatrix();
            gray.setSaturation(0f);
            float contrast = 1.85f;
            float brightness = -55f;
            ColorMatrix boost = new ColorMatrix(new float[]{
                    contrast, 0, 0, 0, brightness,
                    0, contrast, 0, 0, brightness,
                    0, 0, contrast, 0, brightness,
                    0, 0, 0, 1, 0
            });
            gray.postConcat(boost);
            paint.setColorFilter(new ColorMatrixColorFilter(gray));
        }

        canvas.drawBitmap(src, matrix, paint);
        return out;
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}
